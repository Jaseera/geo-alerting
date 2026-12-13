package dev.geofence.service;

import dev.geofence.dto.StatsResponse;
import dev.geofence.entity.RejectedLine;
import dev.geofence.repository.RejectedLineRepository;
import dev.geofence.repository.StatsRepository;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Health, running totals and the inspection of rejected lines (R6). */
@Service
public class OpsService {

    private final StatsRepository stats;
    private final RejectedLineRepository rejections;

    public OpsService(StatsRepository stats, RejectedLineRepository rejections) {
        this.stats = stats;
        this.rejections = rejections;
    }

    public boolean databaseUp() {
        return stats.databaseUp();
    }

    @Transactional(readOnly = true)
    public StatsResponse stats() {
        long[] t = stats.ingestTotals();
        return new StatsResponse(t[0], t[1], t[2], t[3], stats.assetCount(), stats.alertCounts());
    }

    @Transactional(readOnly = true)
    public List<RejectedLine> rejections(long after, int limit) {
        return rejections.findByRejectionIdGreaterThanOrderByRejectionIdAsc(after, Limit.of(limit));
    }
}
