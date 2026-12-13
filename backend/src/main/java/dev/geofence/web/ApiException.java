package dev.geofence.web;

/** A business refusal that maps 1:1 to a problem+json response. */
public class ApiException extends RuntimeException {

    private final ProblemCode code;

    public ApiException(ProblemCode code, String detail) {
        super(detail, null, false, false);   // no stack trace: these are expected outcomes
        this.code = code;
    }

    public ProblemCode code() {
        return code;
    }
}
