package dev.geofence.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Stateless bearer tokens: base64url(username|role|expiryEpochSec) "." base64url(HMAC-SHA256).
 * Stateless so that a token issued by one instance is accepted by the other with no shared session
 * store; the signing key is shared through the database (see TokenKeyProvider).
 * Deliberately small instead of a JWT library: the whole format fits on one screen and is easy to audit.
 */
public final class TokenCodec {

    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();

    private final byte[] key;

    public TokenCodec(byte[] key) {
        if (key.length < 32) {
            throw new IllegalArgumentException("token key must be at least 256 bits");
        }
        this.key = key.clone();
    }

    public String issue(Principal principal, Instant now, Duration ttl) {
        long exp = now.plus(ttl).getEpochSecond();
        String payload = principal.username() + "|" + principal.role().name() + "|" + exp;
        String p = ENC.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return p + "." + ENC.encodeToString(mac(p));
    }

    public Optional<Principal> verify(String token, Instant now) {
        if (token == null || token.length() > 512) {
            return Optional.empty();
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot != token.lastIndexOf('.')) {
            return Optional.empty();
        }
        String p = token.substring(0, dot);
        try {
            byte[] sig = DEC.decode(token.substring(dot + 1));
            if (!MessageDigest.isEqual(sig, mac(p))) {
                return Optional.empty();
            }
            String[] parts = new String(DEC.decode(p), StandardCharsets.UTF_8).split("\\|");
            if (parts.length != 3) {
                return Optional.empty();
            }
            long exp = Long.parseLong(parts[2]);
            if (now.getEpochSecond() >= exp) {
                return Optional.empty();
            }
            return Optional.of(new Principal(parts[0], Role.valueOf(parts[1])));
        } catch (IllegalArgumentException e) {   // bad base64, bad number, unknown role
            return Optional.empty();
        }
    }

    private byte[] mac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
