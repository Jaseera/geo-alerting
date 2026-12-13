package dev.geofence.service;

import dev.geofence.config.AppProperties;
import dev.geofence.dto.BatchResult;
import dev.geofence.model.ParsedLine;
import dev.geofence.model.PositionReport;
import dev.geofence.model.ZoneIndex;
import dev.geofence.repository.IngestRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One batch = one transaction. Parsing happens before the transaction (CPU only, no locks held).
 * Inside the transaction, in this order:
 * <ol>
 *   <li>insert valid reports, ON CONFLICT DO NOTHING (R1: what is not inserted is a duplicate);</li>
 *   <li>lock the current position of every touched asset, in asset_id order (R2);</li>
 *   <li>plan new positions and zone entries in memory (pure, {@link PositionPlanner});</li>
 *   <li>write positions, open alerts (R3 by partial unique index, R5 by trigger);</li>
 *   <li>store rejected lines and add to the running totals (R6).</li>
 * </ol>
 * The batch is idempotent as a whole (R1), so a deadlock victim is simply retried.
 */
@Service
public class IngestService {

    private static final Logger log = LoggerFactory.getLogger(IngestService.class);

    private final ReportParser parser;
    private final IngestRepository repo;
    private final TransactionTemplate tx;
    private final PositionPlanner planner;
    private final int maxRetries;

    private final Counter accepted, duplicates, rejected, late, alertsOpened, retries;
    private final Timer batchTimer;

    public IngestService(ReportParser parser, IngestRepository repo, TransactionTemplate tx, ZoneIndex zones,
                         AppProperties props, MeterRegistry meters) {
        this.parser = parser;
        this.repo = repo;
        this.tx = tx;
        this.planner = new PositionPlanner(zones);
        this.maxRetries = props.ingest().deadlockRetries();
        this.accepted = meters.counter("ingest.lines", "outcome", "accepted");
        this.duplicates = meters.counter("ingest.lines", "outcome", "duplicate");
        this.rejected = meters.counter("ingest.lines", "outcome", "rejected");
        this.late = meters.counter("ingest.late.reports");
        this.alertsOpened = meters.counter("alerts.opened");
        this.retries = meters.counter("ingest.tx.retries");
        this.batchTimer = Timer.builder("ingest.batch").publishPercentiles(0.5, 0.95, 0.99).register(meters);
    }

    public BatchResult ingest(List<String> lines, String requestId) {
        return batchTimer.record(() -> doIngest(lines, requestId));
    }

    private BatchResult doIngest(List<String> lines, String requestId) {
        // 1. Judge every line on its own (outside the transaction).
        List<ParsedLine.Rejected> bad = new ArrayList<>();
        Map<String, PositionReport> valid = new LinkedHashMap<>();   // first occurrence of a reportId in the batch
        int inBatchDuplicates = 0;
        for (int i = 0; i < lines.size(); i++) {
            ParsedLine p = parser.parse(i + 1, lines.get(i));
            switch (p) {
                case ParsedLine.Rejected r -> bad.add(r);
                case ParsedLine.Valid v -> {
                    if (valid.putIfAbsent(v.report().reportId(), v.report()) != null) {
                        inBatchDuplicates++;
                    }
                }
            }
        }
        List<PositionReport> sorted = new ArrayList<>(valid.values());
        sorted.sort(Comparator.comparing(PositionReport::reportId, PositionReport::compareIds));

        // 2. Store, with retry when PostgreSQL picks this transaction as a deadlock victim.
        Outcome outcome = null;
        for (int attempt = 0; ; attempt++) {
            try {
                outcome = tx.execute(status -> store(sorted, bad, lines.size(), requestId));
                break;
            } catch (ConcurrencyFailureException e) {
                if (attempt >= maxRetries) {
                    throw e;
                }
                retries.increment();
                log.warn("Ingest transaction retried after a lock conflict (attempt {})", attempt + 1);
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(5, 25L * (attempt + 1)));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }

        int acc = outcome.accepted();
        int dup = valid.size() - acc + inBatchDuplicates;
        accepted.increment(acc);
        duplicates.increment(dup);
        rejected.increment(bad.size());
        late.increment(outcome.late());
        alertsOpened.increment(outcome.alerts());

        List<BatchResult.LineRejection> rejections = bad.stream()
                .map(r -> new BatchResult.LineRejection(r.line(), r.code().name(), r.detail()))
                .toList();
        return new BatchResult(lines.size(), acc, dup, bad.size(), rejections);
    }

    private record Outcome(int accepted, int late, int alerts) {
    }

    private Outcome store(List<PositionReport> sortedValid, List<ParsedLine.Rejected> bad, int received, String requestId) {
        Set<String> inserted = repo.insertReports(sortedValid);

        // Accepted reports grouped per asset; TreeMap keeps asset order stable.
        Map<String, List<PositionReport>> byAsset = new TreeMap<>();
        for (PositionReport r : sortedValid) {
            if (inserted.contains(r.reportId())) {
                byAsset.computeIfAbsent(r.assetId(), k -> new ArrayList<>()).add(r);
            }
        }

        int lateCount = 0;
        List<PositionPlanner.Entry> entries = new ArrayList<>();
        List<PositionReport> updates = new ArrayList<>();

        Map<String, PositionPlanner.Current> current = repo.lockPositions(byAsset.keySet());

        // New assets: plan against "no position", try to create; any we lose to a concurrent
        // transaction are locked and planned again as existing assets.
        Map<String, PositionPlanner.Plan> newPlans = new TreeMap<>();
        for (Map.Entry<String, List<PositionReport>> e : byAsset.entrySet()) {
            if (!current.containsKey(e.getKey())) {
                newPlans.put(e.getKey(), planner.plan(null, e.getValue()));
            }
        }
        Set<String> created = repo.insertNewPositions(newPlans.values().stream().map(PositionPlanner.Plan::newPosition).toList());
        Set<String> lostRace = new HashSet<>(newPlans.keySet());
        lostRace.removeAll(created);
        if (!lostRace.isEmpty()) {
            current.putAll(repo.lockPositions(lostRace));
        }
        for (String assetId : created) {
            PositionPlanner.Plan p = newPlans.get(assetId);
            entries.addAll(p.entries());
            lateCount += p.late();
        }

        for (Map.Entry<String, List<PositionReport>> e : byAsset.entrySet()) {
            if (created.contains(e.getKey())) {
                continue;
            }
            PositionPlanner.Plan p = planner.plan(current.get(e.getKey()), e.getValue());
            lateCount += p.late();
            entries.addAll(p.entries());
            if (p.newPosition() != null) {
                updates.add(p.newPosition());
            }
        }

        repo.updatePositions(updates);
        int alerts = repo.openAlerts(entries);
        repo.insertRejections(requestId, bad);

        int acceptedCount = inserted.size();
        int dupCount = received - bad.size() - acceptedCount;
        repo.addCounters(ThreadLocalRandom.current().nextInt(16), received, acceptedCount, dupCount, bad.size());
        return new Outcome(acceptedCount, lateCount, alerts);
    }
}
