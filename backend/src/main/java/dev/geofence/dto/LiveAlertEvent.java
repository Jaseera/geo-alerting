package dev.geofence.dto;

import dev.geofence.entity.Alert;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** An alert on the live stream: the contract fields plus version, so the console keeps the newest
 *  state of each alert whatever order the two instances deliver updates in. */
public record LiveAlertEvent(@JsonUnwrapped AlertResponse alert, int version) {

    public static LiveAlertEvent from(Alert a) {
        return new LiveAlertEvent(AlertResponse.from(a), a.getVersion());
    }
}
