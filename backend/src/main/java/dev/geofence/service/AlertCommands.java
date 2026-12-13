package dev.geofence.service;

import dev.geofence.entity.Alert;
import dev.geofence.model.AlertStatus;
import dev.geofence.security.Principal;
import dev.geofence.security.Role;
import dev.geofence.web.ProblemCode;

/**
 * Pure decision table for claim / release / resolve (brief, table 6). Given the alert as read under
 * a row lock and the caller, it says: refuse (with code), no-op (200, nothing changes), or apply.
 */
public final class AlertCommands {

    public enum Kind { APPLY, NOOP, REFUSE }

    public record Decision(Kind kind, ProblemCode refusal, String detail) {
        static Decision apply() { return new Decision(Kind.APPLY, null, null); }
        static Decision noop() { return new Decision(Kind.NOOP, null, null); }
        static Decision refuse(ProblemCode c, String d) { return new Decision(Kind.REFUSE, c, d); }
    }

    private AlertCommands() {
    }

    public static Decision claim(Alert a, Principal who) {
        return switch (a.getStatus()) {
            case OPEN -> Decision.apply();
            case CLAIMED -> who.username().equals(a.getClaimedBy()) ? Decision.noop()
                    : Decision.refuse(ProblemCode.ALERT_ALREADY_CLAIMED, "Alert is already claimed by " + a.getClaimedBy());
            case RESOLVED -> Decision.refuse(ProblemCode.INVALID_STATE, "Alert is resolved");
        };
    }

    public static Decision release(Alert a, Principal who) {
        if (a.getStatus() != AlertStatus.CLAIMED) {
            return Decision.refuse(ProblemCode.INVALID_STATE, "Alert is not claimed");
        }
        if (!who.username().equals(a.getClaimedBy()) && !who.is(Role.SUPERVISOR)) {
            return Decision.refuse(ProblemCode.NOT_ALERT_OWNER, "Alert is owned by " + a.getClaimedBy());
        }
        return Decision.apply();
    }

    public static Decision resolve(Alert a, Principal who) {
        return switch (a.getStatus()) {
            case OPEN -> Decision.refuse(ProblemCode.INVALID_STATE, "Alert is open; claim it first");
            case RESOLVED -> who.username().equals(a.getResolvedBy()) ? Decision.noop()
                    : Decision.refuse(ProblemCode.INVALID_STATE, "Alert was resolved by " + a.getResolvedBy());
            case CLAIMED -> who.username().equals(a.getClaimedBy()) || who.is(Role.SUPERVISOR) ? Decision.apply()
                    : Decision.refuse(ProblemCode.NOT_ALERT_OWNER, "Alert is owned by " + a.getClaimedBy());
        };
    }
}
