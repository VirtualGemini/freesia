package com.freesia.system.iam;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import com.freesia.system.SystemTestApplication;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Public operations command and HTTP prove routine rotation preserves factors and active sessions. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "freesia.iam.security.keys.current=test",
        "freesia.iam.security.keys.versions.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "freesia.iam.security.keys.versions.next=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(PersonalSecurityHttpTest.Vector.class)
class TotpKeyRotationCommandTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("totp_rotation").withUsername("freesia").withPassword("test-only");
    static final GenericContainer<?> VALKEY = new GenericContainer<>("valkey/valkey:8.1.6-alpine").withExposedPorts(6379);
    static { POSTGRES.start(); VALKEY.start(); }
    @DynamicPropertySource static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", VALKEY::getHost);
        registry.add("spring.data.redis.port", () -> VALKEY.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }
    @LocalServerPort int port;
    @Autowired ConfigurableEnvironment environment;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String owner;

    @BeforeAll void initialize() throws Exception {
        Path secret = temporary.resolve("bootstrap-secret");
        Files.writeString(secret, "rotation-owner-password");
        Path output = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=rotation-owner",
                "--password-file=" + secret, "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(), "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + VALKEY.getHost(), "--spring.data.redis.port=" + VALKEY.getMappedPort(6379));
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        owner = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "rotation-owner", "password", "rotation-owner-password"))).path("token").asString();
    }


    @Test void explicitRotationPreservesTheBindingAndDoesNotRequireUsersToBindAgain() throws Exception {
        String account = data(call("POST", "/api/account", owner,
                Map.of("username", "security-rotation", "password", "password", "roleIds", List.of()))).asString();
        String actor = login("security-rotation", "password");
        var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        var codes = data(call("PUT", "/api/account/security/mfa/totp/enable", actor,
                Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082"))).path("recoveryCodes");
        String challenge = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "security-rotation", "password", "password"))).path("mfaChallenge").asString();
        actor = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", challenge, "factor", "recovery", "code", codes.get(0).asString()))).path("token").asString();
        var before = data(call("GET", "/api/account/security/status", actor, null));
        // A well-formed but wrong deployment key passes configuration checks, then fails this account.
        rotateKeys("wrong-key.log", "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=", false);
        assertRotationFailure(account, "SECRET_UNAVAILABLE");
        // Infrastructure-only fault: reject the success audit so the per-account transaction rolls back.
        jdbc.sql("""
                CREATE FUNCTION freesia.reject_rotation_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.action = 'iam:security:rotate-totp-key' AND NEW.result = 1 THEN
                        RAISE EXCEPTION 'rotation audit fault';
                    END IF;
                    RETURN NEW;
                END $$
                """).update();
        jdbc.sql("CREATE TRIGGER reject_rotation_audit BEFORE INSERT ON freesia.sys_operation_log "
                + "FOR EACH ROW EXECUTE FUNCTION freesia.reject_rotation_audit()").update();
        try {
            assertThat(rotateKeys("audit-failure.log", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", false))
                    .contains("rotation audit fault");
            assertRotationFailure(account, "INTERNAL_ERROR");
            assertThat(data(call("GET", "/api/account/security/status", actor, null))).isEqualTo(before);
        } finally {
            jdbc.sql("DROP TRIGGER reject_rotation_audit ON freesia.sys_operation_log").update();
            jdbc.sql("DROP FUNCTION freesia.reject_rotation_audit()").update();
        }
        String output = rotateKeys("rotation.log");
        assertThat(output).contains("TOTP key rotation completed").doesNotContain("GEZDGNBV", codes.get(0).asString());
        var after = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(after.path("securityVersion").asLong()).isEqualTo(before.path("securityVersion").asLong());
        assertThat(after.path("recoveryRemaining").asInt()).isEqualTo(before.path("recoveryRemaining").asInt());
        var refreshed = data(call("POST", "/api/account/security/mfa/totp/recovery-codes", actor,
                Map.of("currentPassword", "password", "code", "755224")));
        assertThat(refreshed.path("recoveryCodes").size()).isEqualTo(12);
        assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(200);
    }

    @Test void pendingEnrollmentUsesTheCurrentKeyAndAMissingCurrentKeyDoesNotConsumeItsProof() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "pending-rotation", "password", "password", "roleIds", List.of())));
        String actor = login("pending-rotation", "password");
        var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        var confirmation = Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082");
        environment.getPropertySources().addFirst(new MapPropertySource("rotation-current",
                Map.of("freesia.iam.security.keys.current", "next")));
        try {
            assertThat(rotateKeys("pending-rotation.log")).contains("remaining=0");
            environment.getPropertySources().addFirst(new MapPropertySource("rotation-current-unavailable",
                    Map.of("freesia.iam.security.keys.versions.next", "unavailable")));
            try {
                var rejected = call("PUT", "/api/account/security/mfa/totp/enable", actor, confirmation);
                assertThat(rejected.statusCode()).isEqualTo(503);
                assertThat(json.readTree(rejected.body()).path("code").asInt()).isEqualTo(10105);
                assertThat(data(call("GET", "/api/account/security/status", actor, null))
                        .path("mfa").path("totp").asBoolean()).isFalse();
            } finally { environment.getPropertySources().remove("rotation-current-unavailable"); }

            // The exact pending proof remains usable after restoring the current deployment key.
            assertThat(data(call("PUT", "/api/account/security/mfa/totp/enable", actor, confirmation))
                    .path("recoveryCodes").size()).isEqualTo(12);
            environment.getPropertySources().addFirst(new MapPropertySource("rotation-old-retired",
                    Map.of("freesia.iam.security.keys.versions.test", "unavailable")));
            String challenge = data(call("POST", "/api/auth/login", null,
                    Map.of("userName", "pending-rotation", "password", "password"))).path("mfaChallenge").asString();
            String signed = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                    Map.of("challenge", challenge, "factor", "totp", "code", "755224"))).path("token").asString();
            var state = data(call("GET", "/api/account/security/status", signed, null));
            assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
            assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(12);
        } finally {
            environment.getPropertySources().remove("rotation-current-unavailable");
            environment.getPropertySources().remove("rotation-old-retired");
            environment.getPropertySources().remove("rotation-current");
        }
    }

    String rotateKeys(String logName) throws Exception {
        return rotateKeys(logName, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", true);
    }
    void assertRotationFailure(String account, String outcome) {
        // CLI audits have no user actor; observe their persisted, redacted record independently.
        assertThat(jdbc.sql("""
                SELECT count(*) FROM freesia.sys_operation_log
                WHERE action='iam:security:rotate-totp-key' AND target_id=:account
                  AND result=0 AND outcome_code=:outcome
                """).param("account", account).param("outcome", outcome).query(Long.class).single()).isEqualTo(1);
    }
    String rotateKeys(String logName, String oldKey, boolean success) throws Exception {
        Path output = temporary.resolve(logName);
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                com.freesia.system.SystemTestApplication.class.getName(), "rotate-totp-keys",
                "--from-version=test", "--to-version=next", "--spring.profiles.active=test",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + VALKEY.getHost(), "--spring.data.redis.port=" + VALKEY.getMappedPort(6379),
                "--spring.data.redis.password="));
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("FREESIA_IAM_SECURITY_KEYS_CURRENT", "next");
        builder.environment().put("FREESIA_IAM_SECURITY_KEYS_VERSIONS_TEST", oldKey);
        builder.environment().put("FREESIA_IAM_SECURITY_KEYS_VERSIONS_NEXT", "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");
        var process = builder.start();
        boolean finished = process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS);
        if (!finished) process.destroyForcibly();
        assertThat(finished).as("The explicit command must finish rather than start an HTTP service").isTrue();
        if (success) assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        else assertThat(process.exitValue()).as(Files.readString(output)).isNotZero();
        return Files.readString(output);
    }
    String login(String username, String password) throws Exception {
        return data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", password))).path("token").asString();
    }
    JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }
    HttpResponse<String> call(String method, String path, String access, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30))
                .header("Accept-Language", "en").header("X-Freesia-CSRF", "1")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (access != null) request.header("Authorization", access);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
