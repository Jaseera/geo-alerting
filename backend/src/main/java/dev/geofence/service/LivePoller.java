package dev.geofence.service;

import dev.geofence.config.AppProperties;
import dev.geofence.dto.LiveAlertEvent;
import dev.geofence.entity.Alert;
import dev.geofence.repository.AlertRepository;
import dev.geofence.repository.AssetRepository;
import dev.geofence.repository.StatsRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * How updates reach browsers from two instances: the database is the bus. Each instance polls for
 * rows whose updated_at moved since its watermark (minus an overlap window, to catch transactions
 * that committed late) and pushes them to its own clients. Positions are STATE, not events: the
 * client keeps the newest observedAt per asset, so re-sent rows are harmless. No broker to operate,
 * and portable to MariaDB. Missed rows are repaired by the client's periodic snapshot re-read.
 */
@Component
public class LivePoller {

    private static final Logger log = LoggerFactory.getLogger(LivePoller.class);

    private final LiveHub hub;
    private final AssetRepository assets;
    private final AlertRepository alerts;
    private final StatsRepository db;
    private final AppProperties.Live props;
    private Instant watermark;
    private long lastHeartbeat;

    public LivePoller(LiveHub hub, AssetRepository assets, AlertRepository alerts, StatsRepository db,
                      AppProperties props) {
        this.hub = hub;
        this.assets = assets;
        this.alerts = alerts;
        this.db = db;
        this.props = props.live();
    }

    @Scheduled(fixedDelayString = "${app.live.poll-interval:PT0.5S}")
    public void poll() {
        try {
            Instant dbNow = db.now();
            if (watermark == null) {
                watermark = dbNow;
                return;
            }
            if (hub.hasClients()) {
                Instant since = watermark.minus(props.pollOverlap());
                List<Object[]> pos = assets.changedSince(since);
                if (!pos.isEmpty()) {
                    hub.broadcast("positions", pos);
                }
                List<Alert> changed = alerts.changedSince(since);
                if (!changed.isEmpty()) {
                    hub.broadcast("alerts", changed.stream().map(LiveAlertEvent::from).toList());
                }
                if (System.currentTimeMillis() - lastHeartbeat > props.heartbeat().toMillis()) {
                    lastHeartbeat = System.currentTimeMillis();
                    hub.broadcast("ping", dbNow.toEpochMilli());
                }
            }
            watermark = dbNow;
        } catch (RuntimeException e) {
            log.warn("Live poll failed: {}", e.getClass().getSimpleName());
        }
    }
}
