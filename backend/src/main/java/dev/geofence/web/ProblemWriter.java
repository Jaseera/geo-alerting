package dev.geofence.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Builds RFC 9457 problem documents. Detail texts are written by us: never exception messages,
 *  stack traces, SQL or internal names. */
@Component
public class ProblemWriter {

    public static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    private final ObjectMapper mapper;

    public ProblemWriter(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public static Map<String, Object> body(ProblemCode code, String detail, String instance) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", code.title());
        body.put("status", code.status().value());
        body.put("code", code.name());
        if (detail != null) {
            body.put("detail", detail);
        }
        if (instance != null) {
            body.put("instance", instance);
        }
        return body;
    }

    public static ResponseEntity<Map<String, Object>> entity(ProblemCode code, String detail, String instance) {
        return ResponseEntity.status(code.status()).contentType(PROBLEM_JSON).body(body(code, detail, instance));
    }

    /** For filters, which run outside Spring MVC exception handling. */
    public void write(HttpServletResponse response, ProblemCode code, String detail, String instance) throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(PROBLEM_JSON.toString());
        mapper.writeValue(response.getOutputStream(), body(code, detail, instance));
    }
}
