package com.freesia.system.iam;

import com.freesia.system.SystemTestApplication;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.parallel.Isolated;
import com.freesia.system.notification.transport.LoopbackSmtp;
import jakarta.mail.Part;
import jakarta.mail.Multipart;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** S1/S3: public security HTTP, real notification interface and an isolated TLS SMTP peer. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "freesia.mail.credentials.current=test",
        "freesia.mail.credentials.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "freesia.iam.security.keys.current=test",
        "freesia.iam.security.keys.versions.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import({PersonalSecurityMailHttpTest.Faults.class, PersonalSecurityHttpTest.Vector.class})
@Isolated("Temporary SMTP TLS trust is restored after each scenario")
class PersonalSecurityMailHttpTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("personal_security_mail").withUsername("freesia").withPassword("test-only");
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
    @TestConfiguration static class Faults {
        static volatile String target;
        @EventListener void failAudit(OperationAudit audit) {
            if (audit.success() && audit.targetId().equals(target) && audit.action().equals("iam:security:email-send"))
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
    @LocalServerPort int port;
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
                "--password-file=" + secret, "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(), "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + VALKEY.getHost(), "--spring.data.redis.port=" + VALKEY.getMappedPort(6379));
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        owner = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "security-mail-owner", "password", "security-mail-owner-password"))).path("token").asString();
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
        data(call("PUT", "/api/settings/verification-settings/email-code", owner,
                Map.of("maxAttempts", 1, "windowSeconds", 300, "recoverySeconds", 60)));
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        SSLContext old = trust(identity);
        try (var peer = new LoopbackSmtp(identity, true)) {
            String sender = sender(peer);
            try {
                data(call("POST", "/api/account/security/email/rebind/send-code", actor,
                        Map.of("proofTicket", proof, "newEmail", "invalid@example.test")));
                peer.await();
                String correct = code(peer.message());
                var bad = call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "invalid@example.test", "newEmailCode", "nonsense"));
                assertThat(bad.statusCode()).isEqualTo(400);
                assertThat(json.readTree(bad.body()).path("code").asInt()).isEqualTo(10109);
                data(call("PUT", "/api/settings/verification-settings/email-code", owner,
                        Map.of("maxAttempts", 5, "windowSeconds", 300, "recoverySeconds", 60)));
                var reused = call("PUT", "/api/account/security/email/rebind", actor,
                        Map.of("proofTicket", proof, "newEmail", "invalid@example.test", "newEmailCode", correct));
                assertThat(reused.statusCode()).isEqualTo(400);
                assertThat(json.readTree(reused.body()).path("code").asInt()).isEqualTo(10109);
                assertThat(data(call("GET", "/api/account/security/status", actor, null)).path("emailLoginEligible").asBoolean()).isFalse();
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + sender, owner, null)); }
        } finally {
            SSLContext.setDefault(old);
            data(call("PUT", "/api/settings/verification-settings/email-code", owner,
                    Map.of("maxAttempts", 5, "windowSeconds", 300, "recoverySeconds", 60)));
        }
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

    @Test void verifiedEmailEnablesMfaWithoutAnotherOwnershipCodeAndDirectLoginDoesNotAddMfa() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "mail-factors", "password", "password", "roleIds", List.of())));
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
                data(call("PUT", "/api/account/security/mfa/email", actor,
                        Map.of("enabled", true, "currentPassword", "password")));
                assertThat(peer.connections.get()).isOne();
                assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(401);
                var pending = data(call("POST", "/api/auth/login", null, Map.of("userName", "mail-factors", "password", "password")));
                assertThat(pending.path("token").isMissingNode()).isTrue();
                String challenge = pending.path("mfaChallenge").asString();
                data(call("POST", "/api/auth/mfa/challenge/send-code", null, Map.of("challenge", challenge)));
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
        String actor = login("mail-both", "password"), proof = identity(actor, "password");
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
                actor = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", initial, "factor", "recovery", "code", recovery.get(0).asString()))).path("token").asString();
                data(call("PUT", "/api/account/security/mfa/email", actor,
                        Map.of("enabled", true, "currentPassword", "password", "factor", "totp", "code", "755224")));
                assertThat(peer.connections.get()).isOne();
                var pending = data(call("POST", "/api/auth/login", null, Map.of("userName", "mail-both", "password", "password")));
                assertThat(pending.path("token").isMissingNode()).isTrue();
                assertThat(pending.path("mfaMethods").toString()).contains("totp", "email", "recovery");
                String challenge = pending.path("mfaChallenge").asString();
                data(call("POST", "/api/auth/mfa/challenge/send-code", null, Map.of("challenge", challenge)));
                String emailCode = code(peer.message());
                String emailSession = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", challenge, "factor", "email", "code", emailCode))).path("token").asString();
                String otherChallenge = data(call("POST", "/api/auth/login", null,
                        Map.of("userName", "mail-both", "password", "password"))).path("mfaChallenge").asString();
                String totpSession = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                        Map.of("challenge", otherChallenge, "factor", "totp", "code", "359152"))).path("token").asString();
                data(call("POST", "/api/auth/login-code/send", null, Map.of("email", "both@example.test")));
                String directCode = code(peer.message());
                var direct = data(call("POST", "/api/auth/login-code/login", null,
                        Map.of("email", "both@example.test", "code", directCode)));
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
