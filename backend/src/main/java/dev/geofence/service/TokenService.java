package dev.geofence.service;

import dev.geofence.config.AppProperties;
import dev.geofence.repository.AppSecretRepository;
import dev.geofence.security.Principal;
import dev.geofence.security.TokenCodec;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Owns the signing key. The first instance to start generates a random key and stores it in
 * app_secret; every other instance reads the same row (INSERT ... ON CONFLICT DO NOTHING, then
 * SELECT), so tokens are valid on both instances and survive restarts. An operator can rotate the
 * key by deleting the row and restarting (all sessions end).
 */
@Service
public class TokenService {

    private static final String KEY_NAME = "token-hmac-key";

    private final TokenCodec codec;
    private final AppProperties props;
    private final Clock clock;

    public TokenService(AppSecretRepository secrets, TransactionTemplate tx, AppProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
        byte[] candidate = new byte[32];
        new SecureRandom().nextBytes(candidate);
        String encoded = Base64.getEncoder().encodeToString(candidate);
        String stored = tx.execute(status -> secrets.getOrCreate(KEY_NAME, encoded));
        this.codec = new TokenCodec(Base64.getDecoder().decode(stored));
    }

    public String issue(Principal p) {
        return codec.issue(p, clock.instant(), props.tokenTtl());
    }

    public Optional<Principal> verify(String token) {
        return codec.verify(token, clock.instant());
    }

    public long ttlSeconds() {
        return props.tokenTtl().toSeconds();
    }
}
