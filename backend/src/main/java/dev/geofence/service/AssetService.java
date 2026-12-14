package dev.geofence.service;

import dev.geofence.entity.AssetPosition;
import dev.geofence.entity.Report;
import dev.geofence.repository.AssetRepository;
import dev.geofence.web.ApiException;
import dev.geofence.web.ProblemCode;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssetService {

    private final AssetRepository repo;

    public AssetService(AssetRepository repo) {
        this.repo = repo;
    }

    /** b = [minLon, minLat, maxLon, maxLat]. */
    @Transactional(readOnly = true)
    public List<AssetPosition> inBox(double[] b, int limit) {
        return repo.inBox(b[0], b[1], b[2], b[3], limit);
    }

    @Transactional(readOnly = true)
    public AssetPosition one(String assetId) {
        return repo.one(assetId).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "No asset " + assetId));
    }

    @Transactional(readOnly = true)
    public List<Report> track(String assetId, Instant from, Instant to, String sourceType, int limit) {
        one(assetId);   // 404 for unknown assets
        return repo.track(assetId, from, to, sourceType, limit);
    }
}
