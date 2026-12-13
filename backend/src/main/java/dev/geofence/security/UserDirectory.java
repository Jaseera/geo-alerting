package dev.geofence.security;

import dev.geofence.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Seeded users, read once at start-up from the mounted users file (a deploy-time secret).
 * The file is the source of truth: both instances read the same file, so they agree.
 */
@Component
public class UserDirectory {

    private static final Logger log = LoggerFactory.getLogger(UserDirectory.class);

    private record Entry(Principal principal, PasswordHasher.Hash hash) {
    }

    private final Map<String, Entry> users = new HashMap<>();
    /** Used for unknown usernames so that a login takes the same time whether the user exists or not. */
    private final PasswordHasher.Hash dummy = PasswordHasher.hash("not-a-password".toCharArray());

    public UserDirectory(AppProperties props, ObjectMapper mapper) throws IOException {
        Path file = Path.of(props.usersFile());
        if (!Files.isReadable(file)) {
            throw new IllegalStateException("Users file not readable at " + file
                    + " (mount it, or set APP_USERS_FILE)");
        }
        JsonNode root = mapper.readTree(file.toFile());
        if (!root.isArray()) {
            throw new IllegalStateException("Users file must be a JSON array");
        }
        for (JsonNode u : root) {
            String username = u.path("username").asText("");
            String password = u.path("password").asText("");
            Role role = Role.valueOf(u.path("role").asText(""));
            if (!username.matches("[A-Za-z0-9._-]{1,64}") || password.isEmpty()) {
                throw new IllegalStateException("Users file has an entry with an invalid username or no password");
            }
            char[] pw = password.toCharArray();
            users.put(username, new Entry(new Principal(username, role), PasswordHasher.hash(pw)));
            java.util.Arrays.fill(pw, '\0');
        }
        // Count only. Never usernames with passwords, never the file content.
        log.info("Loaded {} users from the users file", users.size());
    }

    public Optional<Principal> authenticate(String username, String password) {
        Entry e = username == null ? null : users.get(username);
        char[] pw = password == null ? new char[0] : password.toCharArray();
        boolean ok = PasswordHasher.matches(pw, e == null ? dummy : e.hash());
        java.util.Arrays.fill(pw, '\0');
        return ok && e != null ? Optional.of(e.principal()) : Optional.empty();
    }
}
