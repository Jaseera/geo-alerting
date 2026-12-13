package dev.geofence.dto;

import dev.geofence.entity.RejectedLine;
import dev.geofence.web.Times;

/** One stored rejected line (R6): what was received, why it was rejected and when. */
public record RejectionResponse(long rejectionId, String receivedAt, String requestId, int line, String code,
                                String detail, String raw, int rawLength) {

    public static RejectionResponse from(RejectedLine r) {
        return new RejectionResponse(r.getRejectionId(), Times.format(r.getReceivedAt()), r.getRequestId(),
                r.getLineNo(), r.getCode(), r.getDetail(), r.getRawLine(), r.getRawLength());
    }
}
