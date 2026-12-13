package dev.geofence.controller;

import dev.geofence.config.AppProperties;
import dev.geofence.dto.BatchResult;
import dev.geofence.security.Auth;
import dev.geofence.security.Role;
import dev.geofence.service.IngestService;
import dev.geofence.web.ApiException;
import dev.geofence.web.ProblemCode;
import dev.geofence.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class IngestController {

    private final IngestService service;
    private final AppProperties.Ingest limits;

    public IngestController(IngestService service, AppProperties props) {
        this.service = service;
        this.limits = props.ingest();
    }

    @PostMapping(path = "/api/v1/reports/batch", consumes = "application/x-ndjson", produces = "application/json")
    public BatchResult batch(HttpServletRequest request) throws IOException {
        Auth.require(request, Role.INGEST);
        if (request.getContentLengthLong() > limits.maxBytes()) {
            throw new ApiException(ProblemCode.PAYLOAD_TOO_LARGE, "At most " + limits.maxBytes() + " bytes per request");
        }
        byte[] body = readLimited(request.getInputStream(), limits.maxBytes());
        List<String> lines = splitNonEmpty(decode(body));
        if (lines.size() > limits.maxLines()) {
            throw new ApiException(ProblemCode.PAYLOAD_TOO_LARGE, "At most " + limits.maxLines() + " lines per request");
        }
        return service.ingest(lines, (String) request.getAttribute(RequestIdFilter.MDC_KEY));
    }

    private static byte[] readLimited(InputStream in, int max) throws IOException {
        byte[] data = in.readNBytes(max + 1);
        if (data.length > max) {
            throw new ApiException(ProblemCode.PAYLOAD_TOO_LARGE, "At most " + max + " bytes per request");
        }
        return data;
    }

    /** Invalid UTF-8 becomes U+FFFD: the affected line is then judged (and rejected) on its own. */
    private static String decode(byte[] body) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(body)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new IllegalStateException(e);   // cannot happen with REPLACE
        }
    }

    /** Lines are separated by \n (a trailing \r is dropped). Numbering counts non-empty lines only. */
    static List<String> splitNonEmpty(String body) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start <= body.length()) {
            int nl = body.indexOf('\n', start);
            int end = nl < 0 ? body.length() : nl;
            String line = body.substring(start, end);
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            if (!line.isEmpty()) {
                out.add(line);
            }
            if (nl < 0) {
                break;
            }
            start = nl + 1;
        }
        return out;
    }
}
