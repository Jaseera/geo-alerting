package dev.geofence;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.flywaydb.core.Flyway;

/**
 * Every rule of section 4 against TWO application instances sharing one PostgreSQL, with
 * requests sent in parallel and spread over both instances. Each test uses its own asset ids.
 * Run: mvn verify  (needs Docker for Testcontainers). PositionReport: target/surefire-reports.
 */
class RulesIT {

    static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16.10-alpine");
    static ConfigurableApplicationContext a, b;
    static String[] base = new String[2];
    static HttpClient http = HttpClient.newHttpClient();
    static ObjectMapper json = new ObjectMapper();
    static JdbcTemplate db;
    static String feed, op1, op2, sup;

    // Zone Z-01 Alpha Range: lon 168.0..168.8, lat 38.0..38.6 (RESTRICTED)
    static final double IN_LAT = 38.3, IN_LON = 168.4, OUT_LAT = 37.0, OUT_LON = 168.4;

    @BeforeAll
    static void start() throws Exception {
        pg.start();
        Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()).load().migrate();
        Path users = Files.createTempFile("users", ".json");
        Files.writeString(users, """
                [{"username":"feed","role":"INGEST","password":"f"},{"username":"sup01","role":"SUPERVISOR","password":"s"},
                 {"username":"op01","role":"OPERATOR","password":"o1"},{"username":"op02","role":"OPERATOR","password":"o2"}]""");
        String[] args = {"--server.port=0", "--management.server.port=0", "--spring.datasource.url=" + pg.getJdbcUrl(),
                "--spring.datasource.username=" + pg.getUsername(), "--app.users-file=" + users,
                "--spring.datasource.password=" + pg.getPassword()};
        a = new SpringApplicationBuilder(GeofenceApplication.class).run(args);
        b = new SpringApplicationBuilder(GeofenceApplication.class).run(args);
        base[0] = "http://localhost:" + ((ServletWebServerApplicationContext) a).getWebServer().getPort();
        base[1] = "http://localhost:" + ((ServletWebServerApplicationContext) b).getWebServer().getPort();
        db = a.getBean(JdbcTemplate.class);
        feed = login("feed", "f"); op1 = login("op01", "o1"); op2 = login("op02", "o2"); sup = login("sup01", "s");
    }

    @AfterAll
    static void stop() {
        if (a != null) a.close();
        if (b != null) b.close();
        pg.stop();
    }

    // ---- helpers ---------------------------------------------------------------------------
    static String login(String u, String p) throws Exception {
        return post(0, "/api/v1/auth/login", "{\"username\":\"" + u + "\",\"password\":\"" + p + "\"}", "application/json", null)
                .body().path("accessToken").asText();
    }

    record Res(int status, JsonNode body) {
    }

    static Res post(int inst, String path, String body, String type, String token) throws Exception {
        HttpRequest.Builder r = HttpRequest.newBuilder(URI.create(base[inst % 2] + path))
                .header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) r.header("Authorization", "Bearer " + token);
        HttpResponse<String> res = http.send(r.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(res.statusCode(), res.body().isEmpty() ? json.nullNode() : json.readTree(res.body()));
    }

    static Res get(int inst, String path, String token) throws Exception {
        HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(base[inst % 2] + path))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
        return new Res(res.statusCode(), json.readTree(res.body()));
    }

    static String rep(String id, String asset, String at, double lat, double lon) {
        return "{\"reportId\":\"" + id + "\",\"assetId\":\"" + asset + "\",\"observedAt\":\"" + at
                + "\",\"lat\":" + lat + ",\"lon\":" + lon + ",\"source\":\"SAT-1\"}";
    }

    static Res batch(int inst, String... lines) throws Exception {
        return post(inst, "/api/v1/reports/batch", String.join("\n", lines) + "\n", "application/x-ndjson", feed);
    }

    static <T> List<T> parallel(int n, Callable<T> task) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(n);
        try {
            List<Future<T>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) fs.add(ex.submit(task));
            List<T> out = new ArrayList<>();
            for (Future<T> f : fs) out.add(f.get());
            return out;
        } finally {
            ex.shutdown();
        }
    }

    static int count(String sql, Object... args) {
        return db.queryForObject(sql, Integer.class, args);
    }

    // ---- R1 --------------------------------------------------------------------------------
    @Test
    void r1_redelivery_in_parallel_on_both_instances_changes_nothing() throws Exception {
        String[] lines = {rep("r1-a", "R1-ASSET", "2026-11-02T06:00:00.000Z", OUT_LAT, OUT_LON),
                rep("r1-b", "R1-ASSET", "2026-11-02T06:00:05.000Z", IN_LAT, IN_LON)};
        AtomicInteger i = new AtomicInteger();
        List<Res> rs = parallel(16, () -> batch(i.getAndIncrement(), lines));
        assertThat(rs.stream().mapToInt(r -> r.body().path("accepted").asInt()).sum()).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM report WHERE asset_id='R1-ASSET'")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM alert WHERE asset_id='R1-ASSET'")).isEqualTo(1);
        assertThat(get(1, "/api/v1/assets/R1-ASSET", op1).body().path("reportId").asText()).isEqualTo("r1-b");
    }

    // ---- R2 --------------------------------------------------------------------------------
    @Test
    void r2_late_report_is_track_only_and_raises_no_alert() throws Exception {
        batch(0, rep("r2-new", "R2-ASSET", "2026-11-02T06:10:00.000Z", OUT_LAT, OUT_LON));
        Res late = batch(1, rep("r2-old", "R2-ASSET", "2026-11-02T06:00:00.000Z", IN_LAT, IN_LON));
        assertThat(late.body().path("accepted").asInt()).isEqualTo(1);
        assertThat(get(0, "/api/v1/assets/R2-ASSET", op1).body().path("reportId").asText()).isEqualTo("r2-new");
        assertThat(get(0, "/api/v1/assets/R2-ASSET/track", op1).body().path("items").size()).isEqualTo(2);
        assertThat(get(0, "/api/v1/assets/R2-ASSET/track", op1).body().path("items").get(0).path("reportId").asText()).isEqualTo("r2-old");
        assertThat(count("SELECT count(*) FROM alert WHERE asset_id='R2-ASSET'")).isZero();
    }

    @Test
    void r2_out_of_order_parallel_delivery_converges_to_newest() throws Exception {
        List<String> lines = new ArrayList<>();
        for (int s = 0; s < 40; s++) lines.add(rep("r2p-" + s, "R2P-ASSET", String.format("2026-11-02T06:00:%02d.000Z", s), OUT_LAT, OUT_LON + s * 0.001));
        java.util.Collections.shuffle(lines);
        AtomicInteger i = new AtomicInteger();
        parallel(8, () -> { int k = i.getAndIncrement(); return batch(k, lines.subList(k * 5, k * 5 + 5).toArray(String[]::new)); });
        assertThat(get(0, "/api/v1/assets/R2P-ASSET", op1).body().path("reportId").asText()).isEqualTo("r2p-39");
    }

    // ---- R3 --------------------------------------------------------------------------------
    @Test
    void r3_one_active_alert_per_asset_and_zone_then_new_after_resolve() throws Exception {
        AtomicInteger i = new AtomicInteger();
        parallel(10, () -> { int k = i.getAndIncrement();
            return batch(k, rep("r3-out-" + k, "R3-ASSET", String.format("2026-11-02T06:01:%02d.000Z", 2 * k), OUT_LAT, OUT_LON),
                    rep("r3-in-" + k, "R3-ASSET", String.format("2026-11-02T06:01:%02d.000Z", 2 * k + 1), IN_LAT, IN_LON)); });
        assertThat(count("SELECT count(*) FROM alert WHERE asset_id='R3-ASSET' AND status IN ('OPEN','CLAIMED')")).isEqualTo(1);
        String id = db.queryForObject("SELECT alert_id::text FROM alert WHERE asset_id='R3-ASSET'", String.class);
        post(0, "/api/v1/alerts/" + id + "/claim", "", "application/json", op1);
        post(1, "/api/v1/alerts/" + id + "/resolve", "{\"note\":\"checked\"}", "application/json", op1);
        batch(0, rep("r3-out-z", "R3-ASSET", "2026-11-02T06:05:00.000Z", OUT_LAT, OUT_LON));
        batch(1, rep("r3-in-z", "R3-ASSET", "2026-11-02T06:05:01.000Z", IN_LAT, IN_LON));
        assertThat(count("SELECT count(*) FROM alert WHERE asset_id='R3-ASSET'")).isEqualTo(2);
    }

    // ---- R4 --------------------------------------------------------------------------------
    @Test
    void r4_parallel_claims_exactly_one_wins() throws Exception {
        batch(0, rep("r4-in", "R4-ASSET", "2026-11-02T06:00:00.000Z", IN_LAT, IN_LON));
        String id = db.queryForObject("SELECT alert_id::text FROM alert WHERE asset_id='R4-ASSET'", String.class);
        AtomicInteger i = new AtomicInteger();
        List<Res> rs = parallel(20, () -> { int k = i.getAndIncrement(); return post(k, "/api/v1/alerts/" + id + "/claim", "", "application/json", k % 2 == 0 ? op1 : op2); });
        long ok = rs.stream().filter(r -> r.status() == 200).count();
        String owner = get(0, "/api/v1/alerts/" + id, op1).body().path("claimedBy").asText();
        // The owner's repeated claims are 200 no-ops; the other user always gets 409.
        assertThat(rs.stream().filter(r -> r.status() == 409).allMatch(r -> r.body().path("code").asText().equals("ALERT_ALREADY_CLAIMED"))).isTrue();
        assertThat(ok).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM alert_audit WHERE alert_id = ?::bigint AND action='CLAIMED'", id)).isEqualTo(1);
        assertThat(owner).isIn("op01", "op02");
    }

    // ---- R5 --------------------------------------------------------------------------------
    @Test
    void r5_every_change_is_audited_and_audit_is_append_only() throws Exception {
        batch(0, rep("r5-in", "R5-ASSET", "2026-11-02T06:00:00.000Z", IN_LAT, IN_LON));
        String id = db.queryForObject("SELECT alert_id::text FROM alert WHERE asset_id='R5-ASSET'", String.class);
        post(0, "/api/v1/alerts/" + id + "/claim", "", "application/json", op1);
        post(1, "/api/v1/alerts/" + id + "/claim", "", "application/json", op1);            // no-op, no audit
        assertThat(post(0, "/api/v1/alerts/" + id + "/release", "", "application/json", op2).status()).isEqualTo(403);
        post(1, "/api/v1/alerts/" + id + "/release", "", "application/json", sup);
        post(0, "/api/v1/alerts/" + id + "/claim", "", "application/json", op2);
        assertThat(post(0, "/api/v1/alerts/" + id + "/resolve", "{\"note\":\"" + "x".repeat(501) + "\"}", "application/json", op2).status()).isEqualTo(400);
        post(1, "/api/v1/alerts/" + id + "/resolve", "{\"note\":\"ok\"}", "application/json", op2);
        post(0, "/api/v1/alerts/" + id + "/resolve", "{\"note\":\"ok\"}", "application/json", op2); // no-op
        JsonNode audit = get(0, "/api/v1/alerts/" + id + "/audit", op1).body().path("items");
        List<String> actions = new ArrayList<>();
        audit.forEach(e -> actions.add(e.path("action").asText() + ":" + e.path("actor").asText()));
        assertThat(actions).containsExactly("OPENED:system", "CLAIMED:op01", "RELEASED:sup01", "CLAIMED:op02", "RESOLVED:op02");
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> db.update("UPDATE alert_audit SET actor='x'"));
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> db.update("DELETE FROM alert_audit"));
    }

    // ---- R6 --------------------------------------------------------------------------------
    @Test
    void r6_bad_lines_are_isolated_counted_and_inspectable() throws Exception {
        Res r = batch(0, "{not json", rep("r6-ok1", "R6-ASSET", "2026-11-02T06:00:00.000Z", OUT_LAT, OUT_LON),
                "\"heartbeat\"", "{\"reportId\":\"r6-x\",\"assetId\":\"R6-ASSET\",\"observedAt\":\"yesterday\",\"lat\":1,\"lon\":1}",
                "{\"reportId\":\"r6-nul\\u0000\",\"assetId\":\"R6-ASSET\",\"observedAt\":\"2026-11-02T06:00:00Z\",\"lat\":1,\"lon\":1}",
                "{\"reportId\":\"r6-y\",\"assetId\":\"ast-1\",\"observedAt\":\"2026-11-02T06:00:00Z\",\"lat\":1,\"lon\":1}",
                "{\"reportId\":\"r6-z\",\"assetId\":\"R6-ASSET\",\"observedAt\":\"2026-11-02T06:00:00Z\",\"lat\":\"N/A\",\"lon\":1}",
                "{\"assetId\":\"R6-ASSET\",\"observedAt\":\"2026-11-02T06:00:00Z\",\"lat\":1,\"lon\":1}",
                rep("r6-ok2", "R6-ASSET", "2026-11-02T06:00:01.000Z", OUT_LAT, OUT_LON));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().path("accepted").asInt()).isEqualTo(2);
        assertThat(r.body().path("rejected").asInt()).isEqualTo(7);
        List<String> codes = new ArrayList<>();
        r.body().path("rejections").forEach(x -> codes.add(x.path("line").asInt() + ":" + x.path("code").asText()));
        assertThat(codes).containsExactly("1:MALFORMED_JSON", "3:MALFORMED_JSON", "4:INVALID_TIMESTAMP", "5:INVALID_FIELD",
                "6:INVALID_FIELD", "7:INVALID_COORDINATE", "8:MISSING_FIELD");
        assertThat(get(0, "/api/v1/rejections?limit=500", sup).body().path("items").size()).isGreaterThanOrEqualTo(7);
    }

    // ---- contract details ------------------------------------------------------------------
    @Test
    void contract_errors_are_problem_json() throws Exception {
        assertThat(post(0, "/api/v1/reports/batch", "{}", "text/plain", feed).status()).isEqualTo(415);
        assertThat(post(0, "/api/v1/reports/batch", "{}", "application/x-ndjson", op1).body().path("code").asText()).isEqualTo("FORBIDDEN");
        assertThat(get(0, "/api/v1/assets?bbox=1,2,3,4&limit=0", op1).body().path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(get(0, "/api/v1/assets/NOPE-1", op1).status()).isEqualTo(404);
        assertThat(post(0, "/api/v1/reports/batch", "{}\n".repeat(1001), "application/x-ndjson", feed).status()).isEqualTo(413);
        assertThat(get(0, "/api/v1/stats", "bad").status()).isEqualTo(401);
    }
}
