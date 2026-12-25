package com.freesia.system.iam;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.OperationAuditProbe;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.notification.transport.LoopbackSmtp;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** S1/S3: public security HTTP, real notification interface and an isolated TLS SMTP peer. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "freesia.mail.credentials.current=test",
        "freesia.mail.credentials.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "freesia.iam.security.keys.current=test",
        "freesia.iam.security.keys.versions.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "spring.datasource.hikari.connection-timeout=1000",
        "spring.datasource.hikari.validation-timeout=500"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import({PersonalSecurityMailHttpTest.Faults.class, PersonalSecurityHttpTest.Vector.class})
@Isolated("Temporary SMTP TLS trust is restored after each scenario")
@DirtiesContext
@Testcontainers
class PersonalSecurityMailHttpTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("personal_security_mail").withUsername("freesia").withPassword("test-only");
    @Container
    static final GenericContainer<?> VALKEY = new GenericContainer<>("valkey/valkey:8.1.6-alpine").withExposedPorts(6379);
    private static final TestInfrastructure ENV = TestInfrastructure.dedicated(POSTGRES, VALKEY);
    @DynamicPropertySource static void infrastructure(DynamicPropertyRegistry registry) {
        ENV.register(registry);
        registry.add("spring.datasource.url", () -> ENV.url() + "?connectTimeout=1&socketTimeout=1");
    }
    @Import(OperationAuditProbe.Configuration.class)
    @TestConfiguration static class Faults implements OperationAuditProbe {
        static volatile String target;
        static volatile String action = "iam:security:email-send";
        @Override public void beforeOperation(OperationAudit audit) {
            if (audit.success() && audit.targetId().equals(target) && audit.action().equals(action))
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
    @LocalServerPort int port;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate valkey;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String owner;

    @BeforeAll void initialize() throws Exception {
        Path secret = temporary.resolve("bootstrap-secret");
        Files.writeString(secret, "security-mail-owner-password");
        Path output = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=security-mail-owner",
                "--password-file=" + secret, "--spring.datasource.url=" + ENV.url(),
                "--spring.datasource.username=" + ENV.username(), "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=" + VALKEY.getHost(), "--spring.data.redis.port=" + VALKEY.getMappedPort(6379));
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        owner = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "security-mail-owner", "password", "security-mail-owner-password"))).path("token").asString();
    }

    private static final String CONTROL = "/api/settings/access-control";
    private static final String SEND = "/api/auth/forgot-password/code";
    private static final String RESET = "/api/auth/forgot-password/reset";

    private boolean recoveryEnabled() throws Exception {
        var config = data(call("GET", "/api/auth/access-config", null, null));
        assertThat(config.propertyNames()).containsExactlyInAnyOrder("loginMethods", "forgotPasswordEnabled");
        return config.path("forgotPasswordEnabled").asBoolean();
    }

    @Test void recoveryPolicyIsIndependentOfMailAvailabilityAndRegistrationIsAbsent() throws Exception {
        assertThat(data(call("GET", CONTROL, owner, null)).path("forgotPasswordEnabled").asBoolean()).isTrue();
        assertThat(recoveryEnabled()).isTrue();
        var request = Map.of("email", "unknown@example.test");
        var unavailable = call("POST", SEND, null, request);
        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(json.readTree(unavailable.body()).path("code").asInt()).isEqualTo(10115);
        assertThat(json.readTree(unavailable.body()).path("msg").asString()).contains("Cannot send a verification code");
        for (String path : List.of("/api/auth/register/code", "/api/auth/register", "/api/auth/register/send-code"))
            assertThat(call("POST", path, null, request).statusCode()).isIn(404, 405);
        var before = data(call("GET", "/api/settings/verification-settings", owner, null));
        withMailSender(1, peer -> {
            assertThat(recoveryEnabled()).isTrue();
            try {
                data(call("PUT", CONTROL + "/forgot-password", owner, Map.of("enabled", false)));
                assertThat(recoveryEnabled()).isFalse();
                var disabled = call("POST", SEND, null, request);
                assertThat(disabled.statusCode()).isEqualTo(403);
                assertThat(json.readTree(disabled.body()).path("code").asInt()).isEqualTo(10112);
                assertThat(call("POST", RESET, null, request).statusCode()).isEqualTo(403);
                assertThat(data(call("GET", "/api/settings/verification-settings", owner, null))).isEqualTo(before);
            } finally { data(call("PUT", CONTROL + "/forgot-password", owner, Map.of("enabled", true))); }
            assertThat(peer.connections.get()).isZero();
        });
    }

    private static Map<String, String> reset(String email, String code) {
        return Map.of("email", email, "code", code, "newPassword", " replacement ", "confirmPassword", " replacement ");
    }

    @Test void recoveryAcceptsOnlyActivatedEmailConsumesOnceAndEndsAllSessions() throws Exception {
        String address = "recover@example.test";
        createWithPendingEmail("recover", address);
        var login = Map.of("userName", "recover", "password", "password");
        var first = call("POST", "/api/auth/login", null, login);
        var second = call("POST", "/api/auth/login", null, login);
        String actor = data(first).path("token").asString();
        var email = Map.of("email", " RECOVER@example.test ");
        withMailSender(3, peer -> {
            data(call("PUT", "/api/account/profile", actor, Map.of("email", "recover-profile@example.test")));
            var unknown = data(call("POST", SEND, null, Map.of("email", "unknown@example.test")));
            assertThat(data(call("POST", SEND, null, Map.of("email", "recover-profile@example.test")))).isEqualTo(unknown);
            assertThat(data(call("POST", SEND, null, email))).isEqualTo(unknown);
            assertThat(peer.connections.get()).isZero();
            var version = securityVersion(actor);
            data(call("POST", "/api/account/security/email/qualification/send-code", actor, Map.of("securityVersion", version)));
            String activation = code(peer.message());
            assertCodeRejectedWithoutCredentials(call("POST", RESET, null, reset(address, activation)), 10102);
            data(call("PUT", "/api/account/security/email/qualification", actor, Map.of("code", activation, "securityVersion", version)));
            assertThat(data(call("POST", SEND, null, email))).isEqualTo(unknown);
            String correct = code(peer.message());
            assertThat(data(call("POST", SEND, null, email))).isEqualTo(unknown);
            assertThat(peer.submissions).isEqualTo(2);
            assertCodeRejectedWithoutCredentials(call("POST", RESET, null, reset(address, "bad")), 10102);
            var request = reset(address, correct);
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var a = pool.submit(() -> call("POST", RESET, null, request));
                var b = pool.submit(() -> call("POST", RESET, null, request));
                assertThat(List.of(a.get().statusCode(), b.get().statusCode())).containsExactlyInAnyOrder(200, 400);
            }
            assertThat(text(peer.message(), "text/plain")).doesNotContain(correct, " replacement ");
            assertCodeRejectedWithoutCredentials(call("POST", RESET, null, request), 10102);
            assertSessionRevoked(first);
            assertSessionRevoked(second);
            assertThat(call("POST", "/api/auth/login", null, login).statusCode()).isNotEqualTo(200);
            login(address, " replacement ");
            data(call("GET", "/api/account/info", owner, null));
        });
    }

    private String activateForRecovery(String username, LoopbackSmtp peer) throws Exception {
        String address = username + "@example.test";
        createWithPendingEmail(username, address);
        String actor = login(username, "password");
        long version = securityVersion(actor);
        data(call("POST", "/api/account/security/email/qualification/send-code", actor, Map.of("securityVersion", version)));
        data(call("PUT", "/api/account/security/email/qualification", actor,
                Map.of("code", code(peer.message()), "securityVersion", version)));
        return actor;
    }

    @ParameterizedTest @ValueSource(strings = {"email", "totp", "both"})
    void recoveryPreservesFactorsAndInvalidatesChallenges(String mode) throws Exception {
        String username = "recover-" + mode;
        String address = username + "@example.test";
        withMailSender(3, peer -> {
            String actor = activateForRecovery(username, peer);
            if (!mode.equals("email")) {
                var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                        Map.of("currentPassword", "password", "mode", "enable")));
                var recovery = data(call("PUT", "/api/account/security/mfa/totp/enable", actor,
                        Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082"))).path("recoveryCodes");
                var initial = data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", "password")));
                actor = data(call("POST", "/api/auth/mfa/challenge/verify", null, Map.of("factor", "recovery",
                        "challenge", initial.path("mfaChallenge").asString(), "code", recovery.get(0).asString()))).path("token").asString();
            }
            if (!mode.equals("totp")) {
                data(call("PUT", "/api/account/security/mfa/email", actor, Map.of(
                        "enabled", true, "currentPassword", "password", "factor", "totp", "code", "755224")));
            }
            var previous = data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", "password")));
            data(call("POST", SEND, null, Map.of("email", address)));
            var request = reset(address, code(peer.message()));
            assertThat(data(call("POST", RESET, null, request)).path("notification").asString()).isEqualTo("SMTP_ACCEPTED");
            assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/mfa/challenge/verify", null,
                    Map.of("challenge", previous.path("mfaChallenge").asString(), "factor", "totp", "code", "755224")), 10101);
            var next = data(call("POST", "/api/auth/login", null, Map.of("userName", address, "password", " replacement ")));
            assertThat(next.has("token")).isFalse();
            assertThat(next.path("mfaMethods")).isEqualTo(previous.path("mfaMethods"));
            assertThat(next.path("mfaChallenge").asString()).isNotEqualTo(previous.path("mfaChallenge").asString());
        });
    }

    @ParameterizedTest @ValueSource(strings = {"toggle", "expiry", "attempts", "audit", "email"})
    void recoveryNeverRevivesAnInvalidatedCode(String reason) throws Exception {
        String username = "recover-invalid-" + reason;
        String address = username + "@example.test";
        withMailSender(3, peer -> {
            String actor = activateForRecovery(username, peer);
            String id = data(call("GET", "/api/account/info", actor, null)).path("accountId").asString();
            data(call("POST", SEND, null, Map.of("email", address)));
            String correct = code(peer.message());
            var request = reset(address, correct);
            assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login-code/login", null,
                    Map.of("email", address, "code", correct)), 10109);
            switch (reason) {
                case "toggle" -> {
                    try {
                        data(call("PUT", CONTROL + "/forgot-password", owner, Map.of("enabled", false)));
                        assertThat(call("POST", RESET, null, request).statusCode()).isEqualTo(403);
                    } finally { data(call("PUT", CONTROL + "/forgot-password", owner, Map.of("enabled", true))); }
                }
                case "expiry" -> {
                    String key = "freesia:iam:security-email:" + java.util.HexFormat.of().formatHex(
                            java.security.MessageDigest.getInstance("SHA-256")
                                    .digest(("PASSWORD_RESET\0" + address).getBytes(StandardCharsets.UTF_8)));
                    assertThat(valkey.getExpire(key)).isBetween(290L, 300L);
                    assertThat(valkey.getExpire(key + ":sent")).isBetween(50L, 60L);
                    valkey.expire(key, Duration.ofMillis(5));
                    await().until(() -> !valkey.hasKey(key));
                }
                case "attempts" -> {
                    for (int n = 0; n < 5; n++)
                        assertCodeRejectedWithoutCredentials(call("POST", RESET, null, reset(address, "invalid")), 10102);
                }
                case "audit" -> {
                    Faults.target = id;
                    Faults.action = "iam:security:password-recovery";
                    try {
                        var failure = call("POST", RESET, null, request);
                        assertThat(failure.statusCode()).isEqualTo(503);
                        assertThat(json.readTree(failure.body()).path("code").asInt()).isEqualTo(10113);
                    } finally { Faults.target = null; Faults.action = "iam:security:email-send"; }
                    assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(401);
                }
                case "email" -> data(call("PUT", "/api/account/" + id + "/security/email", owner,
                        Map.of("email", "new-" + address, "securityVersion", securityVersion(actor))));
            }
            assertCodeRejectedWithoutCredentials(call("POST", RESET, null, request), 10102);
            login(username, "password");
        });
    }

    @Test void recoveryAuditsTheMailboxOwnerAsTargetNotActor() throws Exception {
        withMailSender(2, peer -> {
            String actor = activateForRecovery("recover-audit-log", peer);
            String id = data(call("GET", "/api/account/info", actor, null)).path("accountId").asString();
            String email = "recover-audit-log@example.test";
            var sent = call("POST", SEND, null, Map.of("email", email));
            data(sent);
            assertAnonymousAudit(sent, id, "iam:security:recovery-send", 1);
            String wrong = code(peer.message()).equals("000000") ? "111111" : "000000";
            var rejected = call("POST", RESET, null, reset(email, wrong));
            assertCodeRejectedWithoutCredentials(rejected, 10102);
            assertAnonymousAudit(rejected, id, "iam:security:password-recovery", 0);
        });
    }

    private void assertAnonymousAudit(HttpResponse<String> response, String id, String action, int result) throws Exception {
        String trace = response.headers().firstValue("X-Trace-Id").orElseThrow();
        var records = data(call("GET", "/api/log/operation/list?traceId=" + trace + "&actionName=" + action, owner, null)).path("records");
        assertThat(records.size()).isOne();
        var entry = records.get(0);
        assertThat(entry.path("actionName").asString()).isEqualTo(action);
        assertThat(entry.path("targetId").asString()).isEqualTo(id);
        assertThat(entry.path("result").asInt()).isEqualTo(result);
        assertThat(entry.path("accountId").isNull()).isTrue();
        // The same trace also contains the mail trigger audit when a code was submitted.
        assertThat(jdbc.sql("""
                SELECT creator_id IS NULL AND creator_name='System' FROM freesia.sys_operation_log
                WHERE trace_id=? AND action=?
                """).param(trace).param(action).query(Boolean.class).single()).isTrue();
    }

    @Test void recoveryRejectsPasswordReuseOnlyAfterConsumingTheCode() throws Exception {
        withMailSender(2, peer -> {
            String actor = activateForRecovery("recover-same", peer);
            long version = securityVersion(actor);
            String email = "recover-same@example.test";
            data(call("POST", SEND, null, Map.of("email", email)));
            String correct = code(peer.message());
            var request = new java.util.HashMap<>(reset(email, correct));
            request.put("newPassword", "password");
            request.put("confirmPassword", "password");
            request.put("code", correct.equals("000000") ? "111111" : "000000");
            assertCodeRejectedWithoutCredentials(call("POST", RESET, null, request), 10102);
            request.put("code", correct);
            assertCodeRejectedWithoutCredentials(call("POST", RESET, null, request), 10114);
            assertCodeRejectedWithoutCredentials(call("POST", RESET, null, reset(email, correct)), 10102);
            assertThat(securityVersion(actor)).isEqualTo(version);
            login(email, "password");
        });
    }

    @Test void recoveryAllowsRetryOnlyAfterDefiniteRejectionWithoutRevealingTheDeliveryOutcome() throws Exception {
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 3, (attempt, script) -> {
            if (attempt == 2) script.mailReply = 550;
            if (attempt == 3) script.finalReply = null;
        })) {
            String sender = sender(peer);
            try {
                activateForRecovery("recover-retry", peer);
                var request = Map.of("email", "recover-retry@example.test");
                var neutral = data(call("POST", SEND, null, Map.of("email", "unknown@example.test")));
                for (int expected : List.of(2, 3, 3)) {
                    assertThat(data(call("POST", SEND, null, request))).isEqualTo(neutral);
                    assertThat(peer.connections.get()).isEqualTo(expected);
                }
                peer.await();
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void losingTheSenderBlocksNewCodesButDoesNotInvalidateAnIssuedCode() throws Exception {
        String address = "recover-sender@example.test";
        var proof = new java.util.concurrent.atomic.AtomicReference<String>();
        withMailSender(2, peer -> {
            activateForRecovery("recover-sender", peer);
            data(call("POST", SEND, null, Map.of("email", address)));
            proof.set(code(peer.message()));
        });
        var unavailable = call("POST", SEND, null, Map.of("email", address));
        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(unavailable.body()).isEqualTo(call("POST", SEND, null, Map.of("email", "unknown@example.test")).body());
        var changed = data(call("POST", RESET, null, reset(address, proof.get())));
        assertThat(changed.path("notification").asString()).isEqualTo("NOT_ATTEMPTED");
        login(address, " replacement ");
    }

    @Test void recoveryNoticeFailureDoesNotRollBackOrReplay() throws Exception {
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 3, (attempt, script) -> {
            if (attempt == 3) script.mailReply = 550;
        })) {
            String sender = sender(peer);
            try {
                activateForRecovery("recover-notice", peer);
                String address = "recover-notice@example.test";
                data(call("POST", SEND, null, Map.of("email", address)));
                var request = reset(address, code(peer.message()));
                var changed = data(call("POST", RESET, null, request));
                assertThat(changed.path("notification").asString()).isEqualTo("NOT_ACCEPTED_PERMANENT");
                assertCodeRejectedWithoutCredentials(call("POST", RESET, null, request), 10102);
                login(address, " replacement ");
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void concurrentRefreshAndLoginCannotRestoreSessionsAcrossRecovery() throws Exception {
        withMailSender(3, peer -> {
            String actor = activateForRecovery("recover-race", peer);
            String id = data(call("GET", "/api/account/info", actor, null)).path("accountId").asString();
            var login = Map.of("userName", "recover-race", "password", "password");
            var device = call("POST", "/api/auth/login", null, login);
            String cookie = device.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
            String email = "recover-race@example.test";
            data(call("POST", SEND, null, Map.of("email", email)));
            var request = reset(email, code(peer.message()));
            try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
                 var connection = ENV.connect()) {
                connection.setAutoCommit(false);
                try (var lock = connection.prepareStatement("SELECT id FROM freesia.sys_account WHERE id=?::uuid FOR UPDATE")) {
                    lock.setString(1, id);
                    lock.executeQuery().close();
                }
                var rotating = executor.submit(() -> refresh(cookie));
                awaitAccountWaiters(1);
                var recovering = executor.submit(() -> call("POST", RESET, null, request));
                awaitAccountWaiters(2);
                var signingIn = executor.submit(() -> call("POST", "/api/auth/login", null, login));
                awaitAccountWaiters(3);
                connection.commit();
                var rotated = rotating.get();
                data(rotated);
                data(recovering.get());
                assertCodeRejectedWithoutCredentials(signingIn.get(), 10001);
                assertSessionRevoked(device);
                assertSessionRevoked(rotated);
                login(email, " replacement ");
            }
        });
    }

    private void awaitAccountWaiters(int expected) {
        await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock'
                  AND query LIKE '%FROM freesia.sys_account WHERE id=%FOR UPDATE%'
                """).query(Integer.class).single() >= expected);
    }

    @Test void recoverySwitchAuditFailureRollsBackAndRejectsObsoleteFields() throws Exception {
        String path = CONTROL + "/forgot-password";
        assertThat(call("PUT", path, owner, Map.of("enabled", false, "generalRegisterEnabled", true)).statusCode()).isEqualTo(400);
        Faults.target = "forgot-password";
        Faults.action = "settings:access-control:forgot-password";
        try { assertThat(call("PUT", path, owner, Map.of("enabled", false)).statusCode()).isEqualTo(503); }
        finally { Faults.target = null; Faults.action = "iam:security:email-send"; }
        assertThat(data(call("GET", CONTROL, owner, null)).path("forgotPasswordEnabled").asBoolean()).isTrue();
    }

    @Test void uncommittedPreparationDoesNotSendOrConsumeTheRetryIntervalAndSuccessfulBindingGrantsQualification() throws Exception {
        String id = data(call("POST", "/api/account", owner,
                Map.of("username", "mail-bind", "password", "original password ", "roleIds", List.of()))).asString();
        String actor = login("mail-bind", "original password ");
        var proof = identity(actor, "original password ");
        var input = Map.of("proofTicket", proof, "newEmail", "binding@example.test");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true)) {
            String sender = sender(peer);
            try {
                Faults.target = id;
                try { assertThat(call("POST", "/api/account/security/email/rebind/send-code", actor, input).statusCode()).isEqualTo(503); }
                finally { Faults.target = null; }
                assertThat(peer.connections.get()).isZero();
                data(call("POST", "/api/account/security/email/rebind/send-code", actor, input));
                peer.await();
                String code = code(peer.message());
                assertThat(peer.submissions).isOne();
                assertThat(text(peer.message(), "text/plain")).contains(code, "5");
                assertThat(text(peer.message(), "text/html")).contains(code);
                var changed = data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "binding@example.test", "newEmailCode", code)));
                assertThat(changed.path("requiresLogin").asBoolean()).isFalse();
                var state = data(call("GET", "/api/account/security/status", actor, null));
                assertThat(state.path("emailLoginEligible").asBoolean()).isTrue();
                assertThat(state.path("mfa").path("email").asBoolean()).isFalse();
                assertThat(state.toString()).doesNotContain(code);
                assertThat(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "binding@example.test", "newEmailCode", code)).statusCode()).isEqualTo(400);
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void malformedCodeConsumesItsAttemptAndRelaxingPolicyCannotRestoreAnInvalidatedCode() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-invalid", "password", "password", "roleIds", List.of())));
        String actor = login("mail-invalid", "password"), proof = identity(actor, "password");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var server = SecurityTestPeer.start(ENV, temporary);
             var peer = new LoopbackSmtp(identity, true)) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", "invalid@example.test")));
                peer.await();
                String correct = code(peer.message());
                String path = "/api/account/security/email/rebind";
                var malformed = Map.of("proofTicket", proof, "newEmail", "invalid@example.test", "newEmailCode", "nonsense");
                var first = call("PUT", path, actor, malformed);
                assertThat(first.statusCode()).isEqualTo(400);
                assertThat(json.readTree(first.body()).path("code").asInt()).isEqualTo(10102);
                // Change the limit remotely while this code already has one failed attempt.
                emailLimit(server.port(), 2);
                var exhausted = call("PUT", path, actor, malformed);
                assertThat(exhausted.statusCode()).isEqualTo(400);
                assertThat(json.readTree(exhausted.body()).path("code").asInt()).isEqualTo(10109);
                emailLimit(server.port(), 5);
                var reused = call("PUT", path, actor,
                        Map.of("proofTicket", proof, "newEmail", "invalid@example.test", "newEmailCode", correct));
                assertThat(reused.statusCode()).isEqualTo(400);
                assertThat(json.readTree(reused.body()).path("code").asInt()).isEqualTo(10109);
                assertThat(data(call("GET", "/api/account/security/status", actor, null)).path("emailLoginEligible").asBoolean()).isFalse();
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally {
            SSLContext.setDefault(old);
            emailLimit(port, 5);
        }
    }

    private void emailLimit(int server, int attempts) throws Exception {
        data(callAt(server, "PUT", "/api/settings/verification-settings/email-code", owner,
                Map.of("maxAttempts", attempts, "windowSeconds", 300, "recoverySeconds", 60)));
    }

    @Test void pendingSecurityEmailIsAPasswordAliasWithoutGrantingActivation() throws Exception {
        String address = "a".repeat(52) + "+work@example.test";
        createWithPendingEmail("mail-alias", address, " original password ");
        var signed = call("POST", "/api/auth/login", null,
                Map.of("userName", "  " + address.toUpperCase(Locale.ROOT) + "  ", "password", " original password "));
        String token = data(signed).path("token").asString();
        assertThat(data(call("GET", "/api/account/info", token, null)).path("userName").asString()).isEqualTo("mail-alias");
        var pending = data(call("GET", "/api/account/security/status", token, null));
        assertThat(pending.path("emailLoginEligible").asBoolean()).isFalse();
        assertThat(pending.path("emailVerifiedAt").isNull()).isTrue();
        assertLoginAudit(signed, "password", "password", true);
    }

    @Test void passwordLoginPrefersAnExactUsernameAndNeverConsultsContactEmail() throws Exception {
        String address = "shared-name@example.test";
        String emailOwner = createWithPendingEmail("mail-collision", address);
        String token = login(address, "password");
        data(call("PUT", "/api/account/profile", token, Map.of("email", "contact-only@example.test")));
        assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null,
                Map.of("userName", "contact-only@example.test", "password", "password")), 10001);
        String named = data(call("POST", "/api/account", owner,
                Map.of("username", address, "password", "other password", "roleIds", List.of()))).asString();
        assertThat(named).isNotEqualTo(emailOwner);
        String exact = login(address, "other password");
        assertThat(data(call("GET", "/api/account/info", exact, null)).path("accountId").asString()).isEqualTo(named);
        assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null,
                Map.of("userName", address, "password", "password")), 10001);
    }

    @Test void aNewExactUsernameTakesPrecedenceWhileEmailSignInWaitsForTheAccountLock() throws Exception {
        String address = "mail-race@example.test", input = address.toUpperCase(Locale.ROOT);
        String mailboxOwner = createWithPendingEmail("mail-race", address);
        String renamed = data(call("POST", "/api/account", owner,
                Map.of("username", "before-rename", "password", "other password", "roleIds", List.of()))).asString();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var connection = ENV.connect()) {
            connection.setAutoCommit(false);
            int blocker;
            try (var lock = connection.prepareStatement("SELECT pg_backend_pid() FROM freesia.sys_account WHERE id=?::uuid FOR UPDATE")) {
                lock.setString(1, mailboxOwner);
                try (var row = lock.executeQuery()) {
                    assertThat(row.next()).isTrue();
                    blocker = row.getInt(1);
                }
            }
            var inFlight = executor.submit(() -> call("POST", "/api/auth/login", null,
                    Map.of("userName", input, "password", "password")));
            await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.sql("""
                    SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE :blocker = ANY(pg_blocking_pids(pid)))
                    """).param("blocker", blocker).query(Boolean.class).single());
            try (var rename = connection.prepareStatement("UPDATE freesia.sys_account SET username=? WHERE id=?::uuid")) {
                rename.setString(1, input);
                rename.setString(2, renamed);
                assertThat(rename.executeUpdate()).isOne();
            }
            connection.commit();
            assertCodeRejectedWithoutCredentials(inFlight.get(10, java.util.concurrent.TimeUnit.SECONDS), 10001);
        }
        assertThat(login(input, "other password")).isNotBlank();
        assertThat(login(address, "password")).isNotBlank();
    }

    @Test void anUnmatchedIdentifierDoesNotChargeACaseSensitiveUsername() throws Exception {
        String username = "exact-only@example.test";
        data(call("POST", "/api/account", owner, Map.of("username", username, "password", "password", "roleIds", List.of())));
        var unmatched = Map.of("userName", username.toUpperCase(Locale.ROOT), "password", "incorrect");
        for (int i = 0; i < 5; i++) {
            assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null, unmatched), 10001);
        }
        assertThat(login(username, "password")).isNotBlank();
    }

    @Test void disabledAndDeletedAccountsCannotSignInWithTheirSecurityEmail() throws Exception {
        String address = "inactive@example.test";
        String id = createWithPendingEmail("mail-inactive", address);
        var input = Map.of("userName", address, "password", "password");
        data(call("PUT", "/api/account/" + id + "/status", owner, Map.of("enabled", false)));
        assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null, input), 10001);
        var preview = data(call("GET", "/api/account/deletion-preview?ids=" + id, owner, null));
        data(call("DELETE", "/api/account/" + id, owner,
                Map.of("confirmationToken", preview.path("confirmationToken").asString())));
        assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null, input), 10001);
    }

    @Test void signInChoicesBelongToTheLoginPageNotAccountSettings() throws Exception {
        String id = createWithPendingEmail("mail-settings", "settings@example.test");
        String actor = login("mail-settings", "password");
        var security = data(call("GET", "/api/account/" + id + "/detail-card", owner, null)).path("security");
        var status = data(call("GET", "/api/account/security/status", actor, null));
        for (String field : List.of("loginMethods", "disabledLoginMethods", "allowedLoginMethods",
                "effectiveLoginMethods", "adminDisabledLoginMethods", "passwordRequired")) {
            assertThat(security.has(field)).as("detail-card: %s", field).isFalse();
            assertThat(status.has(field)).as("security status: %s", field).isFalse();
        }
        assertThat(security.path("securityEmail").asString()).isEqualTo("settings@example.test");
        assertThat(security.has("emailMfaEnabled")).isTrue();
        assertThat(security.has("totpMfaEnabled")).isTrue();
        assertThat(status.has("emailLoginEligible")).isTrue();
        assertThat(status.has("mfa")).isTrue();
        var config = data(call("GET", "/api/auth/access-config", null, null));
        assertThat(config.path("loginMethods").valueStream().map(JsonNode::asString).toList())
                .containsExactly("password", "email_code");
    }

    @Test void pendingEmailChangesPreserveTotpAndSessionsButInvalidateEarlierChallenges() throws Exception {
        String username = "mail-pending-totp", first = "pending-totp@example.test", next = "next-totp@example.test";
        String id = createWithPendingEmail(username, first);
        String actor = login(first, "password");
        var setup = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        var recovery = data(call("PUT", "/api/account/security/mfa/totp/enable", actor,
                Map.of("proofTicket", setup.path("proofTicket").asString(), "code", "287082"))).path("recoveryCodes");
        String initial = data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", "password")))
                .path("mfaChallenge").asString();
        String device = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", initial, "factor", "totp", "code", "755224"))).path("token").asString();
        String old = data(call("POST", "/api/auth/login", null, Map.of("userName", first, "password", "password")))
                .path("mfaChallenge").asString();
        data(call("PUT", "/api/account/" + id + "/security/email", owner,
                Map.of("email", next, "securityVersion", securityVersion(device))));
        var status = data(call("GET", "/api/account/security/status", device, null));
        assertThat(status.path("mfa").path("totp").asBoolean()).isTrue();
        assertThat(status.path("recoveryRemaining").asInt()).isEqualTo(recovery.size());
        assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", old, "factor", "recovery", "code", recovery.get(0).asString())), 10101);
        for (String alias : List.of(username, next)) {
            var response = call("POST", "/api/auth/login", null, Map.of("userName", alias, "password", "password"));
            var challenge = data(response);
            assertThat(challenge.has("token")).isFalse();
            assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(challenge.path("mfaMethods").valueStream().map(JsonNode::asString).toList())
                    .containsExactlyInAnyOrder("totp", "recovery");
            if (alias.equals(next)) {
                var signed = data(call("POST", "/api/auth/mfa/challenge/verify", null, Map.of("challenge",
                        challenge.path("mfaChallenge").asString(), "factor", "recovery", "code", recovery.get(0).asString())));
                assertThat(signed.path("token").asString()).isNotBlank();
            }
        }
    }

    @Test void usernameAndSecurityEmailShareOnePasswordFailureBudget() throws Exception {
        String name = "mail-budget", email = "budget@example.test";
        createWithPendingEmail(name, email);
        for (String alias : List.of(name, email, name, email.toUpperCase(Locale.ROOT), name)) {
            assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null,
                    Map.of("userName", alias, "password", "incorrect")), 10001);
        }
        for (String alias : List.of(name, email)) {
            var paused = call("POST", "/api/auth/login", null, Map.of("userName", alias, "password", "password"));
            assertThat(paused.statusCode()).isEqualTo(429);
            assertThat(json.readTree(paused.body()).path("code").asInt()).isEqualTo(10004);
            assertThat(paused.headers().allValues("Set-Cookie")).isEmpty();
        }
    }

    String createWithPendingEmail(String username, String address) throws Exception {
        return createWithPendingEmail(username, address, "password");
    }

    String createWithPendingEmail(String username, String address, String password) throws Exception {
        String id = data(call("POST", "/api/account", owner,
                Map.of("username", username, "password", password, "roleIds", List.of()))).asString();
        data(call("PUT", "/api/account/" + id + "/security/email", owner, Map.of("email", address, "securityVersion", 0)));
        return id;
    }

    @FunctionalInterface
    interface MailScenario { void run(LoopbackSmtp peer) throws Exception; }

    private void withMailSender(int submissions, MailScenario scenario) throws Exception {
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, submissions, (attempt, script) -> {})) {
            String sender = sender(peer);
            try { scenario.run(peer); }
            finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    private long securityVersion(String actor) throws Exception {
        return data(call("GET", "/api/account/security/status", actor, null)).path("securityVersion").asLong();
    }

    @Test void securityEmailWritesAndActivationRequireTheObservedVersion() throws Exception {
        String email = "versioned-address@example.test";
        String id = createWithPendingEmail("mail-versioned", email);
        String actor = login(email, "password");
        String manage = "/api/account/" + id + "/security/email";
        String activate = "/api/account/security/email/qualification";
        var before = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(call("POST", activate + "/send-code", actor, null).statusCode()).isEqualTo(400);
        for (var body : List.of(json.createObjectNode(), json.createObjectNode().putNull("securityVersion"),
                json.createObjectNode().put("securityVersion", -1))) {
            assertThat(call("POST", activate + "/send-code", actor, body).statusCode()).isEqualTo(400);
            assertThat(call("PUT", activate, actor, body.deepCopy().put("code", "123456")).statusCode()).isEqualTo(400);
            assertThat(call("PUT", manage, owner, body.deepCopy().putNull("email")).statusCode()).isEqualTo(400);
        }
        assertThat(call("PUT", activate, actor, Map.of("securityVersion", 0, "code", "123456")).statusCode()).isEqualTo(409);
        assertThat(data(call("GET", "/api/account/security/status", actor, null))).isEqualTo(before);
    }

    @Test void managedEmailMustBeSuitableForActivationBeforeSaving() throws Exception {
        String id = data(call("POST", "/api/account", owner,
                Map.of("username", "managed-format", "password", "password", "roleIds", List.of()))).asString();
        String path = "/api/account/" + id + "/security/email";
        for (String invalid : List.of("a".repeat(65) + "@example.test", "two..dots@example.test", ".a@example.test",
                "a.@example.test", "a@.example.test", "a@example..test", "a@-bad.test", "a@bad-.test",
                "a@" + "b".repeat(64) + ".test")) {
            assertThat(call("PUT", path, owner, Map.of("email", invalid, "securityVersion", 0)).statusCode()).isEqualTo(400);
        }
        data(call("PUT", path, owner, Map.of("email", "a".repeat(64) + "@example.test", "securityVersion", 0)));
    }

    @Test void onePersonalActivationVerifiesOwnershipAndQualifiesForDirectLogin() throws Exception {
        String address = "qualification@example.test";
        String id = createWithPendingEmail("mail-qualification", address);
        String actor = login("mail-qualification", "password");
        var before = data(call("GET", "/api/account/security/status", actor, null));
        long version = before.path("securityVersion").asLong();
        assertThat(before.path("email").asString()).isEqualTo(address);
        assertThat(before.path("emailVerifiedAt").isNull()).isTrue();
        assertCodeRejectedWithoutCredentials(call("PUT", "/api/account/security/mfa/email", actor,
                Map.of("enabled", true, "currentPassword", "password")), 10103);
        assertThat(before.path("emailLoginEligible").asBoolean()).isFalse();
        withMailSender(2, peer -> {
            data(call("POST", "/api/auth/login-code/send", null, Map.of("email", address)));
            assertThat(peer.connections.get()).isZero();
            data(call("POST", "/api/account/security/email/qualification/send-code", actor, Map.of("securityVersion", version)));
            String correct = code(peer.message());
            String incorrect = "000000".equals(correct) ? "000001" : "000000";
            assertCodeRejectedWithoutCredentials(call("PUT", "/api/account/security/email/qualification", actor,
                    Map.of("code", incorrect, "securityVersion", version)), 10102);
            assertThat(data(call("GET", "/api/account/security/status", actor, null))).isEqualTo(before);
            assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login-code/login", null,
                    Map.of("email", address, "code", correct)), 10102);
            data(call("PUT", "/api/account/security/email/qualification", actor,
                    Map.of("code", correct, "securityVersion", version)));
            var qualified = data(call("GET", "/api/account/security/status", actor, null));
            assertThat(qualified.path("email").asString()).isEqualTo(address);
            assertThat(qualified.path("emailLoginEligible").asBoolean()).isTrue();
            assertThat(qualified.path("emailVerifiedAt").asString()).isNotBlank();
            assertCodeRejectedWithoutCredentials(call("POST", "/api/account/security/email/qualification/send-code", actor,
                    Map.of("securityVersion", qualified.path("securityVersion").asLong())), 10103);
            assertThat(qualified.path("mfa")).isEqualTo(before.path("mfa"));
            var sent = call("POST", "/api/auth/login-code/send", null, Map.of("email", address));
            data(sent);
            assertAnonymousAudit(sent, id, "iam:security:email-login-send", 1);
            var signed = call("POST", "/api/auth/login-code/login", null,
                    Map.of("email", address, "code", code(peer.message())));
            var credentials = data(signed);
            assertThat(credentials.path("sessionId").asString()).isNotBlank();
            assertThat(credentials.path("mfaChallenge").isMissingNode()).isTrue();
            assertThat(signed.headers().allValues("Set-Cookie").toString()).contains("HttpOnly");
            assertThat(data(call("GET", "/api/account/info", credentials.path("token").asString(), null))
                    .path("accountId").asString()).isEqualTo(id);
            peer.await();
            assertThat(peer.submissions).isEqualTo(2);
        });
    }

    @Test void managementRequiresExplicitChangesAndDoesNotResetUnrelatedStateOrReplayOldProofs() throws Exception {
        String address = "managed-one@example.test";
        String id = createWithPendingEmail("mail-managed", address);
        String path = "/api/account/" + id + "/security/email";
        String actor = login(address, "password");
        var initial = data(call("GET", "/api/account/security/status", actor, null));
        String proof = identity(actor, "password");
        long version = initial.path("securityVersion").asLong();
        var same = data(call("PUT", path, owner, Map.of("email", "  MANAGED-one@EXAMPLE.test  ", "securityVersion", version)));
        assertThat(same.path("changed").asBoolean()).isFalse();
        for (var bad : List.of(Map.of("securityVersion", version), Map.of("email", " ", "securityVersion", version),
                Map.of("email", "not-an-address", "securityVersion", version),
                Map.of("email", address, "emailVerifiedAt", "now", "securityVersion", version))) {
            assertThat(call("PUT", path, owner, bad).statusCode()).isEqualTo(400);
        }
        String taken = "other-managed@example.test";
        createWithPendingEmail("mail-taken", taken);
        var collision = call("PUT", path, owner, Map.of("email", taken.toUpperCase(Locale.ROOT), "securityVersion", version));
        assertThat(collision.statusCode()).isEqualTo(409);
        assertThat(json.readTree(collision.body()).path("code").asInt()).isEqualTo(10107);
        assertThat(data(call("GET", "/api/account/security/status", actor, null))).isEqualTo(initial);
        String replacement = "managed-two@example.test";
        Faults.action = "system:account:manage-security-email";
        Faults.target = id;
        try {
            assertThat(call("PUT", path, owner, Map.of("email", replacement, "securityVersion", version)).statusCode()).isEqualTo(503);
        } finally {
            Faults.target = null;
            Faults.action = "iam:security:email-send";
        }
        assertThat(data(call("GET", "/api/account/security/status", actor, null))).isEqualTo(initial);
        data(call("PUT", path, owner, Map.of("email", replacement, "securityVersion", version)));
        assertThat(call("PUT", path, owner, Map.of("email", address, "securityVersion", version)).statusCode()).isEqualTo(409);
        assertThat(call("POST", "/api/account/security/email/qualification/send-code", actor,
                Map.of("securityVersion", version)).statusCode()).isEqualTo(409);
        assertCodeRejectedWithoutCredentials(call("POST", "/api/account/security/email/rebind/send-code", actor,
                Map.of("proofTicket", proof, "newEmail", address)), 10101);
        assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null,
                Map.of("userName", address, "password", "password")), 10001);
        var updated = data(call("GET", "/api/account/" + id + "/detail-card", owner, null)).path("security");
        assertThat(updated.path("securityEmail").asString()).isEqualTo(replacement);
        assertThat(updated.path("securityVersion").asLong()).isEqualTo(version + 1);
        assertThat(updated.path("emailVerifiedAt").isNull()).isTrue();
        assertThat(login(replacement, "password")).isNotBlank();
        data(call("PUT", path, owner, json.createObjectNode().putNull("email")
                .put("securityVersion", updated.path("securityVersion").asLong())));
        var cleared = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(cleared.path("email").isNull()).isTrue();
        assertThat(cleared.path("emailLoginEligible").asBoolean()).isFalse();
        assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null,
                Map.of("userName", replacement, "password", "password")), 10001);
        assertThat(login("mail-managed", "password")).isNotBlank();
    }

    @Test void pendingMailCanBeReplacedByItsOwnerWithoutSendingNoticesToAnUnverifiedAddress() throws Exception {
        String first = "misspelled@example.test", last = "corrected@example.test";
        String id = createWithPendingEmail("mail-correct", first);
        String actor = login(first, "password");
        String path = "/api/account/" + id + "/security/email";
        withMailSender(2, peer -> {
            long version = securityVersion(actor);
            data(call("POST", "/api/account/security/email/qualification/send-code", actor, Map.of("securityVersion", version)));
            String oldCode = code(peer.message());
            for (String email : List.of("temporary@example.test", first)) {
                var change = data(call("PUT", path, owner, Map.of("email", email, "securityVersion", version)));
                version = change.path("securityVersion").asLong();
                assertThat(change.path("notification").asString()).isEqualTo("NOT_REQUIRED");
            }
            assertCodeRejectedWithoutCredentials(call("PUT", "/api/account/security/email/qualification", actor,
                    Map.of("code", oldCode, "securityVersion", version)), 10109);
            String proof = identity(actor, "password");
            data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                    Map.of("proofTicket", proof, "newEmail", last)));
            var result = data(call("PUT", "/api/account/security/email/rebind", actor,
                    Map.of("proofTicket", proof, "newEmail", last, "newEmailCode", code(peer.message()))));
            assertThat(result.path("notification").asString()).isEqualTo("NOT_REQUIRED");
            var state = data(call("GET", "/api/account/security/status", actor, null));
            assertThat(state.path("email").asString()).isEqualTo(last);
            assertThat(state.path("emailLoginEligible").asBoolean()).isTrue();
            assertThat(state.path("emailVerifiedAt").asString()).isNotBlank();
            peer.await();
            assertThat(peer.submissions).isEqualTo(2);
        });
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void replacingOrClearingAnEmailFactorRevokesSessionsAndDoesNotTransferTrust(boolean clear) throws Exception {
        String address = "admin-factor-" + clear + "@example.test", name = "mail-admin-factor-" + clear;
        String id = createWithPendingEmail(name, address);
        String actor = login(name, "password"), path = "/api/account/" + id + "/security/email";
        long version = securityVersion(actor);
        withMailSender(3, peer -> {
            data(call("POST", "/api/account/security/email/qualification/send-code", actor, Map.of("securityVersion", version)));
            data(call("PUT", "/api/account/security/email/qualification", actor,
                    Map.of("code", code(peer.message()), "securityVersion", version)));
            data(call("PUT", "/api/account/security/mfa/email", actor, Map.of("enabled", true, "currentPassword", "password")));
            data(call("POST", "/api/auth/login-code/send", null, Map.of("email", address)));
            var device = call("POST", "/api/auth/login-code/login", null, Map.of("email", address, "code", code(peer.message())));
            String current = data(device).path("token").asString();
            var same = data(call("PUT", path, owner, Map.of("email", address.toUpperCase(Locale.ROOT),
                    "securityVersion", securityVersion(current))));
            assertThat(same.path("changed").asBoolean()).isFalse();
            var state = data(call("GET", "/api/account/security/status", current, null));
            assertThat(state.path("mfa").path("email").asBoolean()).isTrue();
            String challenge = data(call("POST", "/api/auth/login", null, Map.of("userName", address, "password", "password")))
                    .path("mfaChallenge").asString();
            String next = clear ? null : "admin-replacement@example.test";
            var change = data(call("PUT", path, owner, json.createObjectNode().put("email", next)
                    .put("securityVersion", state.path("securityVersion").asLong())));
            assertThat(change.path("notification").asString()).isEqualTo("SMTP_ACCEPTED");
            peer.await();
            assertThat(text(peer.message(), "text/plain")).doesNotContain("admin-replacement@example.test");
            assertSessionRevoked(device);
            assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/mfa/challenge/send-code", null,
                    Map.of("challenge", challenge)), 10101);
            var fresh = data(call("GET", "/api/account/security/status", login(clear ? name : next, "password"), null));
            assertThat(fresh.path("email").isNull()).isEqualTo(clear);
            assertThat(fresh.path("mfa").path("email").asBoolean()).isFalse();
            assertThat(fresh.path("emailVerifiedAt").isNull()).isTrue();
            assertThat(fresh.path("emailLoginEligible").asBoolean()).isFalse();
        });
    }

    @Test void aDirectLoginCodeHasAFiveMinuteValkeyLifetimeAndRejectsTheCorrectCodeAfterExpiry() throws Exception {
        String address = "direct-expiry@example.test";
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-direct-expiry", "password", "password", "roleIds", List.of())));
        String actor = login("mail-direct-expiry", "password"), proof = identity(actor, "password");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 2, (attempt, script) -> {})) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", address)));
                data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", address, "newEmailCode", code(peer.message()))));
                long started = System.nanoTime();
                data(call("POST", "/api/auth/login-code/send", null, Map.of("email", address)));
                String correct = code(peer.message());
                // This locator is only for observing/shortening TTL in the isolated test Valkey.
                String key = "freesia:iam:security-email:" + java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256")
                                .digest(("DIRECT_LOGIN\0" + address).getBytes(StandardCharsets.UTF_8)));
                Long originalTtl = valkey.getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS);
                long elapsed = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                assertThat(originalTtl).isNotNull().isBetween(Math.max(1L, 300_000L - elapsed - 1_000L), 300_000L);
                var shortened = VALKEY.execInContainer("valkey-cli", "PEXPIRE", key, "100");
                assertThat(shortened.getExitCode()).isZero();
                assertThat(shortened.getStdout().trim()).isEqualTo("1");
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (Boolean.TRUE.equals(valkey.hasKey(key)) && System.nanoTime() < deadline) Thread.sleep(10);
                assertThat(valkey.getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(-2L);
                assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login-code/login", null,
                        Map.of("email", address, "code", correct)), 10109);
                assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(200);
                peer.await();
                assertThat(peer.submissions).isEqualTo(2);
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void aDirectLoginCodeCreatesOnlyOneSessionUnderConcurrentAndSubsequentUse() throws Exception {
        String address = "direct-single-use@example.test";
        String id = data(call("POST", "/api/account", owner,
                Map.of("username", "mail-direct-single-use", "password", "password", "roleIds", List.of()))).asString();
        String actor = login("mail-direct-single-use", "password"), proof = identity(actor, "password");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 2, (attempt, script) -> {})) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", address)));
                data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", address, "newEmailCode", code(peer.message()))));
                data(call("POST", "/api/auth/login-code/send", null, Map.of("email", address)));
                var input = Map.of("email", address, "code", code(peer.message()));
                var ready = new java.util.concurrent.CountDownLatch(2);
                var start = new java.util.concurrent.CountDownLatch(1);
                List<HttpResponse<String>> responses;
                try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                    java.util.concurrent.Callable<HttpResponse<String>> attempt = () -> {
                        ready.countDown();
                        if (!start.await(5, java.util.concurrent.TimeUnit.SECONDS))
                            throw new AssertionError("Concurrent login start timed out");
                        return call("POST", "/api/auth/login-code/login", null, input);
                    };
                    var first = executor.submit(attempt);
                    var second = executor.submit(attempt);
                    try { assertThat(ready.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue(); }
                    finally { start.countDown(); }
                    responses = List.of(first.get(30, java.util.concurrent.TimeUnit.SECONDS),
                            second.get(30, java.util.concurrent.TimeUnit.SECONDS));
                }
                assertThat(responses.stream().map(HttpResponse::statusCode).sorted().toList()).containsExactly(200, 400);
                var winner = responses.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow();
                var rejected = responses.stream().filter(response -> response.statusCode() == 400).findFirst().orElseThrow();
                var credentials = data(winner);
                assertThat(credentials.path("sessionId").asString()).isNotBlank();
                assertThat(winner.headers().allValues("Set-Cookie")).hasSize(1);
                assertCodeRejectedWithoutCredentials(rejected, 10109);
                assertLoginAudit(winner, "email_code", "email_code", true);
                assertLoginAudit(rejected, "email_code", "email_code", false);
                String token = credentials.path("token").asString();
                assertThat(data(call("GET", "/api/account/info", token, null)).path("accountId").asString()).isEqualTo(id);
                // A new HTTP request uses no consumed proof/challenge, isolating the code's own single use.
                assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login-code/login", null, input), 10109);
                assertThat(call("GET", "/api/account/info", token, null).statusCode()).isEqualTo(200);
                peer.await();
                assertThat(peer.submissions).isEqualTo(2);
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void definiteRejectionAllowsImmediateRetryButUnknownAcceptanceRetainsTheInterval() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-outcome", "password", "password", "roleIds", List.of())));
        String actor = login("mail-outcome", "password"), proof = identity(actor, "password");
        var input = Map.of("proofTicket", proof, "newEmail", "outcome@example.test");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 2, (attempt, script) -> {
            if (attempt == 1) script.mailReply = 550;
            else script.finalReply = null;
        })) {
            String sender = sender(peer);
            try {
                var rejected = call("POST", "/api/account/security/email/rebind/send-code", actor, input);
                assertThat(rejected.statusCode()).isEqualTo(503);
                assertThat(json.readTree(rejected.body()).path("code").asInt()).isEqualTo(10111);
                var unknown = call("POST", "/api/account/security/email/rebind/send-code", actor, input);
                assertThat(unknown.statusCode()).isEqualTo(503);
                assertThat(json.readTree(unknown.body()).path("code").asInt()).isEqualTo(10110);
                peer.await();
                assertThat(peer.connections.get()).isEqualTo(2);
                assertThat(call("POST", "/api/account/security/email/rebind/send-code", actor, input).statusCode()).isEqualTo(429);
                assertThat(peer.connections.get()).isEqualTo(2);
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void acceptedCodeWithUnconfirmedRecordSucceedsAndKeepsItsInterval(CapturedOutput output) throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-record-uncertain", "password", "password", "roleIds", List.of())));
        String actor = login("mail-record-uncertain", "password"), proof = identity(actor, "password");
        var input = Map.of("proofTicket", proof, "newEmail", "record-uncertain@example.test");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var peer = new LoopbackSmtp(identity, true, script -> script.finalReplyGate = release)) {
            String sender = sender(peer);
            try {
                try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                    var sending = executor.submit(() -> call("POST", "/api/account/security/email/rebind/send-code", actor, input));
                    boolean paused = false;
                    try {
                        assertThat(peer.dotSeen.await(8, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                        POSTGRES.getDockerClient().pauseContainerCmd(POSTGRES.getContainerId()).exec();
                        paused = true;
                        release.countDown(); // SMTP can return 250; the real database cannot acknowledge its record.
                        var response = sending.get(25, java.util.concurrent.TimeUnit.SECONDS);
                        var result = data(response);
                        var envelope = json.readTree(response.body());
                        assertThat(envelope.path("code").asInt()).isEqualTo(200);
                        assertThat(envelope.path("msg").asString()).isEqualTo("OK");
                        assertThat(result.path("result").asString()).isEqualTo("SMTP_ACCEPTED");
                        assertThat(result.path("recordConfirmed").isBoolean()).isTrue();
                        assertThat(result.path("recordConfirmed").asBoolean()).isFalse();
                        assertThat(result.path("attemptCount").asInt()).isOne();
                        String prefix = Locale.getDefault(Locale.Category.DISPLAY).getLanguage().equals("zh")
                                ? "邮件发送：" : "Mail delivery: ";
                        String warning = prefix + "messageId=" + result.path("id").asString()
                                + " acceptance=ACCEPTED result=SMTP_ACCEPTED recordConfirmed=false auditConfirmed=null";
                        assertThat(output.getAll().lines().filter(line -> line.contains(warning)).toList())
                                .singleElement().asString().contains("WARN").doesNotContain("record-uncertain@example.test");
                        peer.await();
                        assertThat(peer.submissions).isOne();
                    } finally {
                        release.countDown();
                        if (paused) POSTGRES.getDockerClient().unpauseContainerCmd(POSTGRES.getContainerId()).exec();
                    }
                }
                awaitReady();
                var repeated = call("POST", "/api/account/security/email/rebind/send-code", actor, input);
                assertThat(repeated.statusCode()).isEqualTo(429);
                assertThat(json.readTree(repeated.body()).path("code").asInt()).isEqualTo(10108);
                assertThat(peer.connections.get()).isOne();
                data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "record-uncertain@example.test",
                                "newEmailCode", code(peer.message()))));
                assertThat(data(call("GET", "/api/account/security/status", actor, null))
                        .path("emailLoginEligible").asBoolean()).isTrue();
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { release.countDown(); SSLContext.setDefault(old); }
    }

    @Test void directCodeSendIsNeutralDuringValkeyFailureAndRecoveryDoesNotReplayIt() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-neutral", "password", "password", "roleIds", List.of())));
        String actor = login("mail-neutral", "password"), proof = identity(actor, "password");
        data(call("PUT", "/api/account/profile", actor, Map.of("email", "ineligible-neutral@example.test")));
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 2, (attempt, script) -> {})) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", "neutral@example.test")));
                data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "neutral@example.test", "newEmailCode", code(peer.message()))));
                VALKEY.getDockerClient().pauseContainerCmd(VALKEY.getContainerId()).exec();
                try {
                    for (String email : List.of("neutral@example.test", "unknown-neutral@example.test", "ineligible-neutral@example.test")) {
                        var unavailable = call("POST", "/api/auth/login-code/send", null, Map.of("email", email));
                        assertThat(unavailable.statusCode()).as(email).isEqualTo(503);
                        assertThat(json.readTree(unavailable.body()).path("code").asInt()).isEqualTo(503);
                        assertThat(unavailable.headers().allValues("Set-Cookie")).isEmpty();
                    }
                    assertThat(peer.connections.get()).isOne();
                } finally { VALKEY.getDockerClient().unpauseContainerCmd(VALKEY.getContainerId()).exec(); }
                awaitReady();
                data(call("POST", "/api/auth/login-code/send", null, Map.of("email", "unknown-neutral@example.test")));
                assertThat(peer.connections.get()).isOne();
                var sent = call("POST", "/api/auth/login-code/send", null, Map.of("email", "neutral@example.test"));
                data(sent);
                peer.await();
                assertThat(peer.connections.get()).isEqualTo(2);
                assertThat(peer.submissions).isEqualTo(2);
                String staleCode = code(peer.message());
                String emailSwitch = "/api/settings/access-control/email-login";
                data(call("PUT", emailSwitch, owner, Map.of("enabled", false)));
                assertThat(call("POST", "/api/auth/login-code/send", null, Map.of("email", "neutral@example.test")).statusCode()).isNotEqualTo(200);
                data(call("PUT", emailSwitch, owner, Map.of("enabled", true)));
                assertThat(call("POST", "/api/auth/login-code/login", null,
                        Map.of("email", "neutral@example.test", "code", staleCode)).statusCode()).isNotEqualTo(200);
                var repeated = call("POST", "/api/auth/login-code/send", null, Map.of("email", "neutral@example.test"));
                assertThat(json.readTree(repeated.body())).isEqualTo(json.readTree(sent.body()));
                assertThat(peer.connections.get()).isEqualTo(2);
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void verifiedEmailEnablesMfaWithoutAnotherOwnershipCodeAndDirectLoginDoesNotAddMfa() throws Exception {
        String id = data(call("POST", "/api/account", owner,
                Map.of("username", "mail-factors", "password", "password", "roleIds", List.of()))).asString();
        String actor = login("mail-factors", "password"), proof = identity(actor, "password");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 5, (attempt, script) -> {})) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", "factors@example.test")));
                String bindingCode = code(peer.message());
                data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "factors@example.test", "newEmailCode", bindingCode)));
                var status = data(call("GET", "/api/account/security/status", actor, null));
                assertThat(status.path("email").asString()).isEqualTo("factors@example.test");
                assertThat(status.path("emailMasked").asString()).isEqualTo("f*****s@example.test");
                data(call("PUT", "/api/account/security/mfa/email", actor,
                        Map.of("enabled", true, "currentPassword", "password")));
                assertThat(peer.connections.get()).isOne();
                assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(401);
                var pending = data(call("POST", "/api/auth/login", null, Map.of("userName", "mail-factors", "password", "password")));
                assertThat(pending.path("token").isMissingNode()).isTrue();
                String loginSwitch = "/api/settings/access-control/password-login";
                data(call("PUT", loginSwitch, owner, Map.of("enabled", false)));
                data(call("PUT", loginSwitch, owner, Map.of("enabled", true)));
                assertThat(call("POST", "/api/auth/mfa/challenge/send-code", null,
                        Map.of("challenge", pending.path("mfaChallenge").asString())).statusCode()).isNotEqualTo(200);
                pending = data(call("POST", "/api/auth/login", null, Map.of("userName", "mail-factors", "password", "password")));
                assertThat(pending.path("mfaEmailMasked").asString()).isEqualTo("f*****s@example.test");
                assertThat(pending.toString()).doesNotContain("factors@example.test");
                String challenge = pending.path("mfaChallenge").asString();
                var sent = call("POST", "/api/auth/mfa/challenge/send-code", null, Map.of("challenge", challenge));
                data(sent);
                assertAnonymousAudit(sent, id, "iam:security:login-factor-send", 1);
                String mfaCode = code(peer.message());
                assertThat(call("POST", "/api/auth/login-code/login", null,
                        Map.of("email", "factors@example.test", "code", mfaCode)).statusCode()).isEqualTo(400);
                data(call("POST", "/api/auth/login-code/send", null, Map.of("email", "factors@example.test")));
                String directCode = code(peer.message());
                var direct = data(call("POST", "/api/auth/login-code/login", null,
                        Map.of("email", "factors@example.test", "code", directCode)));
                assertThat(direct.path("mfaChallenge").isMissingNode()).isTrue();
                String first = direct.path("token").asString();
                String second = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", challenge, "factor", "email", "code", mfaCode))).path("token").asString();
                data(call("POST", "/api/account/security/mfa/email/send-code", first, Map.of("purpose", "EMAIL_DISABLE")));
                String disable = code(peer.message());
                data(call("PUT", "/api/account/security/mfa/email", first,
                        Map.of("enabled", false, "currentPassword", "password", "factor", "email", "code", disable)));
                for (String token : List.of(first, second))
                    assertThat(call("GET", "/api/account/info", token, null).statusCode()).isEqualTo(401);
                String normal = login("mail-factors", "password");
                var state = data(call("GET", "/api/account/security/status", normal, null));
                assertThat(state.path("emailLoginEligible").asBoolean()).isTrue();
                assertThat(state.path("mfa").path("email").asBoolean()).isFalse();
                var changed = data(call("PUT", "/api/account/security/password", normal, Map.of("currentPassword", "password",
                        "newPassword", " new password ", "confirmPassword", " new password ")));
                assertThat(changed.path("notification").asString()).isEqualTo("SMTP_ACCEPTED");
                peer.await();
                assertThat(peer.submissions).isEqualTo(5);
                assertThat(text(peer.message(), "text/plain")).doesNotContain(" new password ", directCode, bindingCode);
                assertThat(call("GET", "/api/account/info", normal, null).statusCode()).isEqualTo(401);
                assertThat(login("mail-factors", " new password ")).isNotBlank();
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void bothEnabledFactorsRemainSelectableForPasswordLoginWhileDirectEmailLoginBypassesBoth() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-both", "password", "password", "roleIds", List.of())));
        var wrongPassword = call("POST", "/api/auth/login", null, Map.of("userName", "mail-both", "password", "incorrect"));
        assertThat(wrongPassword.statusCode()).isEqualTo(400);
        assertLoginAudit(wrongPassword, "password", "password", false);
        var passwordLogin = call("POST", "/api/auth/login", null, Map.of("userName", "mail-both", "password", "password"));
        String actor = data(passwordLogin).path("token").asString(), proof = identity(actor, "password");
        assertLoginAudit(passwordLogin, "password", "password", true);
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 3, (attempt, script) -> {})) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", "both@example.test")));
                data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "both@example.test", "newEmailCode", code(peer.message()))));
                var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                        Map.of("currentPassword", "password", "mode", "enable")));
                var recovery = data(call("PUT", "/api/account/security/mfa/totp/enable", actor,
                        Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082"))).path("recoveryCodes");
                String initial = data(call("POST", "/api/auth/login", null,
                        Map.of("userName", "mail-both", "password", "password"))).path("mfaChallenge").asString();
                var wrongRecovery = call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", initial, "factor", "recovery", "code", "invalid"));
                assertThat(wrongRecovery.statusCode()).isEqualTo(400);
                assertLoginAudit(wrongRecovery, "password_recover", "mfa", false);
                var recovered = call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", initial, "factor", "recovery", "code", recovery.get(0).asString()));
                actor = data(recovered).path("token").asString();
                assertLoginAudit(recovered, "password_recover", "mfa", true);
                data(call("PUT", "/api/account/security/mfa/email", actor,
                        Map.of("enabled", true, "currentPassword", "password", "factor", "totp", "code", "755224")));
                assertThat(peer.connections.get()).isOne();
                var byEmail = call("POST", "/api/auth/login", null, Map.of("userName", "both@example.test", "password", "password"));
                assertThat(byEmail.headers().allValues("Set-Cookie")).isEmpty();
                var pending = data(byEmail);
                assertThat(pending.path("token").isMissingNode()).isTrue();
                assertThat(pending.path("mfaMethods").toString()).contains("totp", "email", "recovery");
                String challenge = pending.path("mfaChallenge").asString();
                data(call("POST", "/api/auth/mfa/challenge/send-code", null, Map.of("challenge", challenge)));
                String emailCode = code(peer.message());
                var wrongEmail = call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", challenge, "factor", "email", "code", "invalid"));
                assertThat(wrongEmail.statusCode()).isEqualTo(400);
                assertLoginAudit(wrongEmail, "password_email", "mfa", false);
                var emailLogin = call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", challenge, "factor", "email", "code", emailCode));
                String emailSession = data(emailLogin).path("token").asString();
                assertLoginAudit(emailLogin, "password_email", "mfa", true);
                String otherChallenge = data(call("POST", "/api/auth/login", null,
                        Map.of("userName", "mail-both", "password", "password"))).path("mfaChallenge").asString();
                var wrongTotp = call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", otherChallenge, "factor", "totp", "code", "invalid"));
                assertThat(wrongTotp.statusCode()).isEqualTo(400);
                assertLoginAudit(wrongTotp, "password_totp", "mfa", false);
                var totpLogin = call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", otherChallenge, "factor", "totp", "code", "359152"));
                String totpSession = data(totpLogin).path("token").asString();
                assertLoginAudit(totpLogin, "password_totp", "mfa", true);
                data(call("POST", "/api/auth/login-code/send", null, Map.of("email", "both@example.test")));
                String directCode = code(peer.message());
                var wrongDirect = call("POST", "/api/auth/login-code/login", null,
                        Map.of("email", "both@example.test", "code", "invalid"));
                assertThat(wrongDirect.statusCode()).isEqualTo(400);
                assertLoginAudit(wrongDirect, "email_code", "email_code", false);
                var directLogin = call("POST", "/api/auth/login-code/login", null,
                        Map.of("email", "both@example.test", "code", directCode));
                var direct = data(directLogin);
                assertLoginAudit(directLogin, "email_code", "email_code", true);
                assertThat(direct.path("mfaChallenge").isMissingNode()).isTrue();
                for (String token : List.of(emailSession, totpSession, direct.path("token").asString())) {
                    var state = data(call("GET", "/api/account/security/status", token, null));
                    assertThat(state.path("mfa").path("email").asBoolean()).isTrue();
                    assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
                }
                peer.await();
                assertThat(peer.submissions).isEqualTo(3);
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @Test void notificationFailuresNeverRollBackEmailReplacementOrPasswordChange() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-notices", "password", "password", "roleIds", List.of())));
        String actor = login("mail-notices", "password"), proof = identity(actor, "password");
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true, 4, (attempt, script) -> {
            if (attempt >= 3) script.mailReply = 550;
        })) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", "notice-old@example.test")));
                data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "notice-old@example.test", "newEmailCode", code(peer.message()))));
                String replacement = identity(actor, "password");
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", replacement, "newEmail", "notice-new@example.test")));
                var changed = data(call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", replacement, "newEmail", "notice-new@example.test", "newEmailCode", code(peer.message()))));
                assertThat(changed.path("notification").asString()).isEqualTo("NOT_ACCEPTED_PERMANENT");
                var state = data(call("GET", "/api/account/security/status", actor, null));
                assertThat(state.path("email").asString()).isEqualTo("notice-new@example.test");
                assertCodeRejectedWithoutCredentials(call("POST", "/api/auth/login", null,
                        Map.of("userName", "notice-old@example.test", "password", "password")), 10001);
                assertThat(login("notice-new@example.test", "password")).isNotBlank();
                assertThat(state.path("emailLoginEligible").asBoolean()).isTrue();
                var password = data(call("PUT", "/api/account/security/password", actor,
                        Map.of("currentPassword", "password", "newPassword", " new password ", "confirmPassword", " new password ")));
                assertThat(password.path("notification").asString()).isEqualTo("NOT_ACCEPTED_PERMANENT");
                peer.await();
                assertThat(peer.connections.get()).isEqualTo(4);
                assertThat(call("POST", "/api/auth/login", null, Map.of("userName", "mail-notices", "password", "password"))
                        .statusCode()).isEqualTo(400);
                assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(401);
                String signed = login("mail-notices", " new password ");
                assertThat(data(call("GET", "/api/account/security/status", signed, null)).path("email").asString())
                        .isEqualTo("notice-new@example.test");
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @ParameterizedTest
    @ValueSource(booleans={false,true})
    void administratorPasswordAuditRollbackPreservesEmailAndOptionalTotpWithoutRestoringSessions(boolean totp) throws Exception {
        String username=totp ? "reset-rollback-both" : "reset-rollback-email";
        String address=username+"@example.test";
        String id=data(call("POST","/api/account",owner,
                Map.of("username",username,"password","password","roleIds",List.of()))).asString();
        String actor=login(username,"password"), proof=identity(actor,"password");
        var identity=LoopbackSmtp.identity(temporary,"IP:127.0.0.1");
        SSLContext old=trust(identity);
        try (var peer=new LoopbackSmtp(identity,true,3,(attempt,script)->{})) {
            String sender=sender(peer);
            try {
                data(call("POST","/api/account/security/email/rebind/send-code",actor,
                        Map.of("proofTicket",proof,"newEmail",address)));
                data(call("PUT","/api/account/security/email/rebind",actor,
                        Map.of("proofTicket",proof,"newEmail",address,"newEmailCode",code(peer.message()))));
                if (totp) {
                    String binding=data(call("POST","/api/account/security/mfa/totp/provision",actor,
                            Map.of("currentPassword","password","mode","enable"))).path("proofTicket").asString();
                    String recovery=data(call("PUT","/api/account/security/mfa/totp/enable",actor,
                            Map.of("proofTicket",binding,"code","287082"))).path("recoveryCodes").get(0).asString();
                    String pending=data(call("POST","/api/auth/login",null,
                            Map.of("userName",username,"password","password"))).path("mfaChallenge").asString();
                    actor=data(call("POST","/api/auth/mfa/challenge/verify",null,
                            Map.of("challenge",pending,"factor","recovery","code",recovery))).path("token").asString();
                }
                data(call("PUT","/api/account/security/mfa/email",actor,totp
                        ? Map.of("enabled",true,"currentPassword","password","factor","totp","code","755224")
                        : Map.of("enabled",true,"currentPassword","password")));
                data(call("POST","/api/auth/login-code/send",null,Map.of("email",address)));
                var established=call("POST","/api/auth/login-code/login",null,Map.of("email",address,"code",code(peer.message())));
                String access=data(established).path("token").asString();
                String refresh=established.headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
                var before=data(call("GET","/api/account/security/status",access,null));
                Faults.target=id; Faults.action="system:account:reset-password";
                HttpResponse<String> rejected;
                try {
                    rejected=call("PUT","/api/account/"+id+"/security/password",owner,Map.of("newPassword","replacement password"));
                    assertThat(rejected.statusCode()).isEqualTo(503);
                } finally { Faults.target=null; Faults.action="iam:security:email-send"; }
                assertThat(call("GET","/api/account/info",access,null).statusCode()).isEqualTo(401);
                assertThat(client.send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/auth/refresh"))
                        .header("Cookie",refresh).header("X-Freesia-CSRF","1").POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
                assertThat(call("POST","/api/auth/login",null,
                        Map.of("userName",username,"password","replacement password")).statusCode()).isEqualTo(400);
                var login=call("POST","/api/auth/login",null,Map.of("userName",username,"password","password"));
                var challenge=data(login);
                assertThat(challenge.path("token").isMissingNode()).isTrue();
                assertThat(login.headers().allValues("Set-Cookie")).isEmpty();
                assertThat(challenge.path("mfaMethods").valueStream().map(JsonNode::asString).toList())
                        .containsExactlyInAnyOrderElementsOf(totp ? List.of("email","totp","recovery") : List.of("email"));
                data(call("POST","/api/auth/mfa/challenge/send-code",null,Map.of("challenge",challenge.path("mfaChallenge").asString())));
                String recovered=data(call("POST","/api/auth/mfa/challenge/verify",null,
                        Map.of("challenge",challenge.path("mfaChallenge").asString(),"factor","email","code",code(peer.message()))))
                        .path("token").asString();
                var after=data(call("GET","/api/account/security/status",recovered,null));
                assertThat(after.path("mfa")).isEqualTo(before.path("mfa"));
                assertThat(after.path("email").asString()).isEqualTo(address);
                assertThat(after.path("emailLoginEligible").asBoolean()).isTrue();
                assertThat(after.path("recoveryRemaining")).isEqualTo(before.path("recoveryRemaining"));
                String trace=rejected.headers().firstValue("X-Trace-Id").orElseThrow();
                var audits=data(call("GET","/api/log/operation/observations?targetId="+id,owner,null)).valueStream()
                        .filter(row->trace.equals(row.path("traceId").asString())).toList();
                assertThat(audits).hasSize(1);
                assertThat(audits.getFirst().path("success").asBoolean()).isFalse();
                assertThat(audits.getFirst().path("outcomeCode").asString()).isEqualTo("SERVICE_UNAVAILABLE");
                assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
                peer.await();
                assertThat(peer.submissions).isEqualTo(3);
            } finally { data(call("DELETE","/api/mail-account/delete?id="+sender,owner,null)); }
        } finally { SSLContext.setDefault(old); }
    }

    @ParameterizedTest
    @ValueSource(booleans={false,true})
    void administratorPasswordValkeyTimeoutPreservesEmailAndOptionalTotpAndAllowsExplicitRecovery(boolean totp) throws Exception {
        String username=totp ? "reset-valkey-both" : "reset-valkey-email";
        String address=username+"@example.test";
        String id=data(call("POST","/api/account",owner,
                Map.of("username",username,"password","password","roleIds",List.of()))).asString();
        String actor=login(username,"password"), proof=identity(actor,"password");
        var identity=LoopbackSmtp.identity(temporary,"IP:127.0.0.1");
        SSLContext old=trust(identity);
        try (var peer=new LoopbackSmtp(identity,true,3,(attempt,script)->{})) {
            String sender=sender(peer);
            try {
                data(call("POST","/api/account/security/email/rebind/send-code",actor,
                        Map.of("proofTicket",proof,"newEmail",address)));
                data(call("PUT","/api/account/security/email/rebind",actor,
                        Map.of("proofTicket",proof,"newEmail",address,"newEmailCode",code(peer.message()))));
                if (totp) {
                    String binding=data(call("POST","/api/account/security/mfa/totp/provision",actor,
                            Map.of("currentPassword","password","mode","enable"))).path("proofTicket").asString();
                    String recovery=data(call("PUT","/api/account/security/mfa/totp/enable",actor,
                            Map.of("proofTicket",binding,"code","287082"))).path("recoveryCodes").get(0).asString();
                    String pending=data(call("POST","/api/auth/login",null,
                            Map.of("userName",username,"password","password"))).path("mfaChallenge").asString();
                    actor=data(call("POST","/api/auth/mfa/challenge/verify",null,
                            Map.of("challenge",pending,"factor","recovery","code",recovery))).path("token").asString();
                }
                data(call("PUT","/api/account/security/mfa/email",actor,totp
                        ? Map.of("enabled",true,"currentPassword","password","factor","totp","code","755224")
                        : Map.of("enabled",true,"currentPassword","password")));
                data(call("POST","/api/auth/login-code/send",null,Map.of("email",address)));
                var established=call("POST","/api/auth/login-code/login",null,Map.of("email",address,"code",code(peer.message())));
                var before=data(call("GET","/api/account/security/status",data(established).path("token").asString(),null));
                var pendingLogin=call("POST","/api/auth/login",null,Map.of("userName",username,"password","password"));
                var challenge=data(pendingLogin);
                assertThat(challenge.path("token").isMissingNode()).isTrue();
                assertThat(pendingLogin.headers().allValues("Set-Cookie")).isEmpty();
                data(call("POST","/api/auth/mfa/challenge/send-code",null,
                        Map.of("challenge",challenge.path("mfaChallenge").asString())));
                var verification=Map.of("challenge",challenge.path("mfaChallenge").asString(),"factor","email","code",code(peer.message()));
                String endpoint="/api/account/"+id+"/security/password";
                HttpResponse<String> rejected;
                boolean paused=false;
                try (var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                    try (var connection=ENV.connect()) {
                        connection.setAutoCommit(false);
                        try (var statement=connection.prepareStatement("SELECT id FROM freesia.sys_account WHERE id=?::uuid FOR UPDATE")) {
                            statement.setString(1,id); statement.executeQuery().close();
                        }
                        var resetting=executor.submit(() -> call("PUT",endpoint,owner,Map.of("newPassword","replacement password")));
                        long deadline=System.nanoTime()+Duration.ofSeconds(5).toNanos();
                        boolean waiting=false;
                        while (System.nanoTime()<deadline) {
                            waiting=jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock' "
                                    +"AND query LIKE 'SELECT enabled,deleted,session_version,password_hash%FOR UPDATE%'")
                                    .query(Long.class).single()>0;
                            if (waiting) break;
                            Thread.sleep(10);
                        }
                        assertThat(waiting).as("The authenticated reset must reach the real account row lock").isTrue();
                        VALKEY.getDockerClient().pauseContainerCmd(VALKEY.getContainerId()).exec();
                        paused=true;
                        connection.commit();
                        rejected=resetting.get(20,java.util.concurrent.TimeUnit.SECONDS);
                        assertThat(rejected.statusCode()).isEqualTo(503);
                        var unavailable=call("POST","/api/auth/mfa/challenge/verify",null,verification);
                        assertThat(unavailable.statusCode()).isEqualTo(503);
                        assertThat(unavailable.headers().allValues("Set-Cookie")).isEmpty();
                        assertThat(json.readTree(unavailable.body()).path("data").path("token").isMissingNode()).isTrue();
                    } finally {
                        if (paused) VALKEY.getDockerClient().unpauseContainerCmd(VALKEY.getContainerId()).exec();
                    }
                }
                awaitReady();
                assertThat(call("POST","/api/auth/login",null,
                        Map.of("userName",username,"password","replacement password")).statusCode()).isEqualTo(400);
                var freshLogin=call("POST","/api/auth/login",null,Map.of("userName",username,"password","password"));
                var freshChallenge=data(freshLogin);
                assertThat(freshChallenge.path("mfaChallenge").asString()).isNotBlank();
                assertThat(freshChallenge.path("token").isMissingNode()).isTrue();
                assertThat(freshLogin.headers().allValues("Set-Cookie")).isEmpty();
                assertThat(freshChallenge.path("mfaMethods").valueStream().map(JsonNode::asString).toList())
                        .containsExactlyInAnyOrderElementsOf(totp ? List.of("email","totp","recovery") : List.of("email"));
                var recovered=call("POST","/api/auth/mfa/challenge/verify",null,verification);
                var after=data(call("GET","/api/account/security/status",data(recovered).path("token").asString(),null));
                assertThat(after.path("mfa")).isEqualTo(before.path("mfa"));
                assertThat(after.path("email").asString()).isEqualTo(address);
                assertThat(after.path("emailLoginEligible").asBoolean()).isTrue();
                assertThat(after.path("recoveryRemaining")).isEqualTo(before.path("recoveryRemaining"));
                String trace=rejected.headers().firstValue("X-Trace-Id").orElseThrow();
                var audits=data(call("GET","/api/log/operation/observations?targetId="+id,owner,null)).valueStream()
                        .filter(row->trace.equals(row.path("traceId").asString())).toList();
                assertThat(audits).hasSize(1);
                assertThat(audits.getFirst().path("success").asBoolean()).isFalse();
                // The management audit records the infrastructure exception before HTTP maps it to 503.
                assertThat(audits.getFirst().path("outcomeCode").asString()).isEqualTo("INTERNAL_ERROR");
                data(call("PUT",endpoint,owner,Map.of("newPassword","replacement password")));
                assertSessionRevoked(established); assertSessionRevoked(recovered);
                assertThat(call("POST","/api/auth/login",null,Map.of("userName",username,"password","password")).statusCode()).isEqualTo(400);
                var replacementLogin=call("POST","/api/auth/login",null,
                        Map.of("userName",username,"password","replacement password"));
                var replacement=data(replacementLogin);
                assertThat(replacement.path("token").isMissingNode()).isTrue();
                assertThat(replacementLogin.headers().allValues("Set-Cookie")).isEmpty();
                assertThat(replacement.path("mfaMethods").valueStream().map(JsonNode::asString).toList())
                        .containsExactlyInAnyOrderElementsOf(totp ? List.of("email","totp","recovery") : List.of("email"));
                assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
                peer.await();
                assertThat(peer.submissions).isEqualTo(3);
            } finally { data(call("DELETE","/api/mail-account/delete?id="+sender,owner,null)); }
        } finally { SSLContext.setDefault(old); }
    }

    void assertSessionRevoked(HttpResponse<String> device) throws Exception {
        assertThat(call("GET","/api/account/info",data(device).path("token").asString(),null).statusCode()).isEqualTo(401);
        String refresh=device.headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
        assertThat(refresh(refresh).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> refresh(String cookie) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/refresh"))
                .timeout(Duration.ofSeconds(30)).header("Cookie", cookie).header("X-Freesia-CSRF", "1")
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }

    void assertCodeRejectedWithoutCredentials(HttpResponse<String> response, int expectedCode) {
        assertThat(response.statusCode()).isEqualTo(400);
        var error = json.readTree(response.body());
        assertThat(error.path("code").asInt()).isEqualTo(expectedCode);
        assertThat(error.path("data").isNull()).isTrue();
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    }

    String identity(String actor, String password) throws Exception {
        return data(call("POST", "/api/account/security/email/rebind/proof/verify", actor,
                Map.of("currentPassword", password, "purpose", "EMAIL_BIND"))).path("proofTicket").asString();
    }
    String sender(LoopbackSmtp peer) throws Exception {
        String group = data(call("POST", "/api/mail-group/create", owner,
                Map.of("name", "security-" + java.util.UUID.randomUUID()))).asString();
        return data(call("POST", "/api/mail-account/create", owner,
                Map.ofEntries(Map.entry("name", "security-" + java.util.UUID.randomUUID()), Map.entry("groupId", group),
                        Map.entry("username", LoopbackSmtp.USER), Map.entry("password", LoopbackSmtp.PASSWORD),
                        Map.entry("host", "127.0.0.1"), Map.entry("port", peer.port()), Map.entry("fromAddress", "sender@example.test"),
                        Map.entry("sslEnabled", 1), Map.entry("starttls", 0), Map.entry("enabled", 1)))).asString();
    }
    static SSLContext trust(LoopbackSmtp.Identity identity) throws Exception {
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); trust.init(identity.trustedClient());
        SSLContext next = SSLContext.getInstance("TLS"), old = SSLContext.getDefault();
        next.init(null, trust.getTrustManagers(), null); SSLContext.setDefault(next); return old;
    }
    static String code(Part message) throws Exception {
        var match = java.util.regex.Pattern.compile("(?<![0-9])[0-9]{6}(?![0-9])").matcher(text(message, "text/plain"));
        assertThat(match.find()).isTrue(); return match.group();
    }
    static String text(Part part, String type) throws Exception {
        if (part.isMimeType(type)) return (String) part.getContent();
        if (part.getContent() instanceof Multipart multiple) {
            for (int i = 0; i < multiple.getCount(); i++) {
                String found = text(multiple.getBodyPart(i), type); if (!found.isEmpty()) return found;
            }
        }
        return "";
    }

    String login(String username, String password) throws Exception {
        return data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", password))).path("token").asString();
    }
    void assertLoginAudit(HttpResponse<String> response, String method, String stage, boolean success) throws Exception {
        String trace = response.headers().firstValue("X-Trace-Id").orElseThrow();
        var matching = data(call("GET", "/api/log/login/list?size=100", owner, null)).path("records")
                .valueStream().filter(row -> trace.equals(row.path("traceId").asString())).toList();
        assertThat(matching).hasSize(1);
        var audit = matching.getFirst();
        assertThat(audit.path("eventType").asString()).isEqualTo("LOGIN");
        assertThat(audit.path("loginMethod").asString()).isEqualTo(method);
        assertThat(audit.path("stage").asString()).isEqualTo(stage);
        assertThat(audit.path("result").asInt()).isEqualTo(success ? 1 : 0);
        if (success) assertThat(audit.path("sessionId").asString())
                .isEqualTo(data(response).path("sessionId").asString());
    }
    void awaitReady() throws Exception {
        Instant deadline = Instant.now().plusSeconds(15);
        do {
            if (call("GET", "/actuator/health/readiness", null, null).statusCode() == 200) return;
            Thread.sleep(100);
        } while (Instant.now().isBefore(deadline));
        throw new AssertionError("Isolated PostgreSQL/Valkey did not recover");
    }
    JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }
    HttpResponse<String> call(String method, String path, String access, Object body) throws Exception {
        return callAt(port, method, path, access, body);
    }
    private HttpResponse<String> callAt(int server, String method, String path, String access, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + server + path)).timeout(Duration.ofSeconds(30))
                .header("Accept-Language", "en").header("X-Freesia-CSRF", "1")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (access != null) request.header("Authorization", access);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
