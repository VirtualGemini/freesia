package com.freesia.system.iam;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.OperationAuditProbe;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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

import static com.freesia.system.RoleHttpFixture.configuredRole;
import static org.assertj.core.api.Assertions.assertThat;

/** S1: real HTTP and infrastructure; TOTP expectations are the independent RFC 6238 SHA1 vector. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "freesia.iam.security.keys.current=test",
        "freesia.iam.security.keys.versions.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(PersonalSecurityHttpTest.Vector.class)
@DirtiesContext
class PersonalSecurityHttpTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void infrastructure(DynamicPropertyRegistry registry) {
        ENV.register(registry);
    }
    @Import(OperationAuditProbe.Configuration.class)
    @TestConfiguration static class Vector implements OperationAuditProbe {
        static volatile String failedTarget;
        static volatile String committedTarget;
        static volatile boolean injected;
        @Override public void beforeOperation(OperationAudit audit) {
            if (audit.success() && audit.targetId().equals(committedTarget) && audit.action().equals("iam:security:totp-bind"))
                OperationAuditProbe.failAfterCommit(() -> injected = true);
            if (audit.success() && audit.targetId().equals(failedTarget) && audit.action().equals("iam:security:totp-bind"))
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
        @Bean Clock securityClock() { return Clock.fixed(Instant.ofEpochSecond(59), ZoneOffset.UTC); }
        @Bean SecureRandom securityRandom() {
            return new SecureRandom() {
                @Override public void nextBytes(byte[] bytes) {
                    if (bytes.length != 20) throw new IllegalArgumentException("Only the RFC TOTP seed uses this fixture");
                    System.arraycopy("12345678901234567890".getBytes(StandardCharsets.US_ASCII), 0, bytes, 0, 20);
                }
            };
        }
    }
    @LocalServerPort int port;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String owner;

    @BeforeAll void initialize() throws Exception {
        Path secret = temporary.resolve("bootstrap-secret");
        Files.writeString(secret, "security-owner-password");
        Path output = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=security-owner",
                "--password-file=" + secret, "--spring.datasource.url=" + ENV.url(),
                "--spring.datasource.username=" + ENV.username(), "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=" + ENV.redisHost(), "--spring.data.redis.port=" + ENV.redisPort(),
                "--spring.data.redis.database=" + ENV.redisDatabase());
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        owner = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "security-owner", "password", "security-owner-password"))).path("token").asString();
    }

    @Test void bindingRequiresTheCurrentPasswordAndNewCodeThenShowsTwelveCodesAndRevokesEveryDevice() throws Exception {
        data(call("POST", "/api/account", owner,
                Map.of("username", "security-bind", "password", "verbatim password ", "roleIds", List.of())));
        String first = login("security-bind", "verbatim password ");
        String second = login("security-bind", "verbatim password ");
        assertThat(call("POST", "/api/account/security/mfa/totp/provision", first,
                Map.of("currentPassword", "wrong", "mode", "enable")).statusCode()).isEqualTo(400);
        assertThat(data(call("GET", "/api/account/security/status", first, null)).path("mfa").path("totp").asBoolean()).isFalse();
        var provision = data(call("POST", "/api/account/security/mfa/totp/provision", first,
                Map.of("currentPassword", "verbatim password ", "mode", "enable")));
        assertThat(provision.path("secret").asString()).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        assertThat(provision.path("expiresInSeconds").asInt()).isEqualTo(300);
        assertThat(provision.path("otpAuthUri").asString()).contains("otpauth://totp/", "digits=6", "period=30");
        var invalid = call("PUT", "/api/account/security/mfa/totp/enable", first,
                Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "000000"));
        assertThat(invalid.statusCode()).isEqualTo(400);
        var enabled = call("PUT", "/api/account/security/mfa/totp/enable", first,
                Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082"));
        var result = data(enabled);
        assertThat(result.path("recoveryCodes").size()).isEqualTo(12);
        assertThat(enabled.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(enabled.body()).doesNotContain("GEZDGNBV", "verbatim password", "totpCipher");
        for (String token : List.of(first, second))
            assertThat(call("GET", "/api/account/info", token, null).statusCode()).isEqualTo(401);
    }

    @Test void proofsBelongToOneAccountAndCancellationOrReopeningCannotActivateOldMaterials() throws Exception {
        data(call("POST", "/api/account", owner, Map.of("username", "security-proof", "password", "password", "roleIds", List.of())));
        data(call("POST", "/api/account", owner, Map.of("username", "security-other", "password", "password", "roleIds", List.of())));
        String actor = login("security-proof", "password"), other = login("security-other", "password");
        var first = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        String proof = first.path("proofTicket").asString();
        assertThat(call("PUT", "/api/account/security/mfa/totp/enable", other, Map.of("proofTicket", proof, "code", "287082"))
                .statusCode()).isEqualTo(400);
        data(call("POST", "/api/account/security/proof/cancel", actor, Map.of("proofTicket", proof)));
        assertThat(call("PUT", "/api/account/security/mfa/totp/enable", actor, Map.of("proofTicket", proof, "code", "287082"))
                .statusCode()).isEqualTo(400);
        var second = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        assertThat(call("PUT", "/api/account/security/mfa/totp/enable", actor,
                Map.of("proofTicket", second.path("proofTicket").asString(), "code", "287082")).statusCode()).isEqualTo(400);
        assertThat(data(call("GET", "/api/account/security/status", actor, null)).path("mfa").path("totp").asBoolean()).isFalse();
    }

    @Test void competingConfirmationsCannotReturnTwoRecoverySets() throws Exception {
        data(call("POST", "/api/account", owner, Map.of("username", "security-race", "password", "password", "roleIds", List.of())));
        String actor = login("security-race", "password");
        var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        var input = Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082");
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> call("PUT", "/api/account/security/mfa/totp/enable", actor, input));
            var second = workers.submit(() -> call("PUT", "/api/account/security/mfa/totp/enable", actor, input));
            var responses = List.of(first.get(), second.get());
            assertThat(responses.stream().filter(r -> r.statusCode() == 200).count()).isOne();
            assertThat(responses.stream().filter(r -> r.body().contains("recoveryCodes")).count()).isOne();
            assertThat(responses.stream().filter(r -> r.statusCode() != 200).findFirst().orElseThrow().statusCode()).isIn(400, 401);
        }
    }

    @Test void committedBindingStillReturnsTheOriginalRecoveryCodesAfterACallbackFailure() throws Exception {
        String id = data(call("POST", "/api/account", owner,
                Map.of("username", "security-committed", "password", "password", "roleIds", List.of()))).asString();
        String actor = login("security-committed", "password");
        var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        Vector.committedTarget = id;
        try {
            var enabled = call("PUT", "/api/account/security/mfa/totp/enable", actor,
                    Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082"));
            assertThat(Vector.injected).isTrue();
            assertThat(data(enabled).path("recoveryCodes").size()).isEqualTo(12);
            assertThat(enabled.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        } finally { Vector.committedTarget = null; }
        assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(401);
    }

    @Test void auditRollbackPreservesUnboundStateButNeverRestoresRevokedSessions() throws Exception {
        String id = data(call("POST", "/api/account", owner,
                Map.of("username", "security-rollback", "password", "password", "roleIds", List.of()))).asString();
        String actor = login("security-rollback", "password");
        var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        Vector.failedTarget = id;
        try {
            assertThat(call("PUT", "/api/account/security/mfa/totp/enable", actor,
                    Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082")).statusCode()).isEqualTo(503);
        } finally { Vector.failedTarget = null; }
        assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(401);
        String recovered = login("security-rollback", "password");
        var state = data(call("GET", "/api/account/security/status", recovered, null));
        assertThat(state.path("mfa").path("totp").asBoolean()).isFalse();
        assertThat(state.path("recoveryRemaining").asInt()).isZero();
        assertThat(call("PUT", "/api/account/security/mfa/totp/enable", recovered,
                Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082")).statusCode()).isEqualTo(400);
        var retry = data(call("POST", "/api/account/security/mfa/totp/provision", recovered,
                Map.of("currentPassword", "password", "mode", "enable")));
        assertThat(data(call("PUT", "/api/account/security/mfa/totp/enable", recovered,
                Map.of("proofTicket", retry.path("proofTicket").asString(), "code", "287082"))).path("recoveryCodes").size()).isEqualTo(12);
    }

    @Test void regenerationInvalidatesOldProofsAndSelfDisableKeepsTheCurrentSession() throws Exception {
        data(call("POST", "/api/account", owner, Map.of("username", "security-regenerate", "password", "password", "roleIds", List.of())));
        String actor = login("security-regenerate", "password");
        var provision = data(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("currentPassword", "password", "mode", "enable")));
        var original = data(call("PUT", "/api/account/security/mfa/totp/enable", actor,
                Map.of("proofTicket", provision.path("proofTicket").asString(), "code", "287082"))).path("recoveryCodes");
        String challenge = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "security-regenerate", "password", "password"))).path("mfaChallenge").asString();
        actor = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", challenge, "factor", "recovery", "code", original.get(0).asString()))).path("token").asString();
        String waiting = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "security-regenerate", "password", "password"))).path("mfaChallenge").asString();
        var replacement = data(call("POST", "/api/account/security/mfa/totp/recovery-codes", actor,
                Map.of("currentPassword", "password", "code", "755224")));
        assertThat(replacement.path("requiresLogin").asBoolean()).isFalse();
        assertThat(replacement.path("recoveryCodes").size()).isEqualTo(12);
        assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(200);
        var state = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(12);
        assertThat(state.toString()).doesNotContain(replacement.path("recoveryCodes").get(0).asString(), "GEZDGNBV");
        assertThat(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", waiting, "factor", "recovery", "code", original.get(1).asString())).statusCode()).isEqualTo(400);
        assertThat(call("PUT", "/api/account/security/mfa/totp/disable", actor,
                Map.of("currentPassword", "password", "code", "755224")).statusCode()).isEqualTo(400);
        assertThat(call("PUT", "/api/account/security/mfa/totp/disable", actor,
                Map.of("currentPassword", "password", "code", replacement.path("recoveryCodes").get(0).asString()))
                .statusCode()).isEqualTo(400);
        assertThat(data(call("PUT", "/api/account/security/mfa/totp/disable", actor,
                Map.of("currentPassword", "password", "code", "359152"))).path("requiresLogin").asBoolean()).isFalse();
        var disabled = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(disabled.path("mfa").path("totp").asBoolean()).isFalse();
        assertThat(disabled.path("recoveryRemaining").asInt()).isZero();
        String normal = login("security-regenerate", "password");
        assertThat(data(call("GET", "/api/account/security/status", normal, null)).path("recoveryRemaining").asInt()).isZero();
    }

    @Test void lostBindingResponseCannotBeReadAgainButAuthenticatorLoginCanRegenerateRecoveryCodes() throws Exception {
        String username = "security-lost-binding-response";
        data(call("POST", "/api/account", owner, Map.of("username", username, "password", "password", "roleIds", List.of())));
        String before = login(username, "password");
        String proof = data(call("POST", "/api/account/security/mfa/totp/provision", before,
                Map.of("currentPassword", "password", "mode", "enable"))).path("proofTicket").asString();
        discardSuccessfulResponse("PUT", "/api/account/security/mfa/totp/enable", before,
                Map.of("proofTicket", proof, "code", "287082"));
        assertThat(call("GET", "/api/account/info", before, null).statusCode()).isEqualTo(401);
        var pending = data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", "password")));
        assertThat(pending.path("token").isMissingNode()).isTrue();
        String actor = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", pending.path("mfaChallenge").asString(), "factor", "totp", "code", "755224")))
                .path("token").asString();
        var state = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
        assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(12);
        assertThat(state.path("recoveryCodes").isMissingNode()).isTrue();
        assertThat(state.toString()).doesNotContain("GEZDGNBV", "otpAuthUri", "proofTicket");
        var replay = call("PUT", "/api/account/security/mfa/totp/enable", actor,
                Map.of("proofTicket", proof, "code", "287082"));
        assertThat(replay.statusCode()).isEqualTo(400);
        assertThat(replay.body()).doesNotContain("recoveryCodes", "GEZDGNBV");
        var replacement = data(call("POST", "/api/account/security/mfa/totp/recovery-codes", actor,
                Map.of("currentPassword", "password", "code", "359152")));
        assertThat(replacement.path("recoveryCodes").size()).isEqualTo(12);
        assertThat(replacement.path("requiresLogin").asBoolean()).isFalse();
        String challenge = data(call("POST", "/api/auth/login", null,
                Map.of("userName", username, "password", "password"))).path("mfaChallenge").asString();
        String recovered = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", challenge, "factor", "recovery", "code", replacement.path("recoveryCodes").get(0).asString())))
                .path("token").asString();
        assertThat(data(call("GET", "/api/account/security/status", recovered, null)).path("recoveryRemaining").asInt()).isEqualTo(11);
        assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(200);
    }

    @Test void lostRegenerationResponseKeepsTheSessionAndRequiresANewAuthenticatorCodeToReplaceTheHiddenSet() throws Exception {
        String username = "security-lost-regeneration-response";
        data(call("POST", "/api/account", owner, Map.of("username", username, "password", "password", "roleIds", List.of())));
        String before = login(username, "password");
        String proof = data(call("POST", "/api/account/security/mfa/totp/provision", before,
                Map.of("currentPassword", "password", "mode", "enable"))).path("proofTicket").asString();
        var original = data(call("PUT", "/api/account/security/mfa/totp/enable", before,
                Map.of("proofTicket", proof, "code", "287082"))).path("recoveryCodes");
        String challenge = data(call("POST", "/api/auth/login", null,
                Map.of("userName", username, "password", "password"))).path("mfaChallenge").asString();
        String actor = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", challenge, "factor", "recovery", "code", original.get(0).asString())))
                .path("token").asString();
        var input = Map.of("currentPassword", "password", "code", "755224");
        discardSuccessfulResponse("POST", "/api/account/security/mfa/totp/recovery-codes", actor, input);
        var state = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(12);
        assertThat(state.path("recoveryCodes").isMissingNode()).isTrue();
        assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
        var replay = call("POST", "/api/account/security/mfa/totp/recovery-codes", actor, input);
        assertThat(replay.statusCode()).isEqualTo(400);
        assertThat(json.readTree(replay.body()).path("code").asInt()).isEqualTo(10106);
        assertThat(replay.body()).doesNotContain("recoveryCodes");
        String waiting = data(call("POST", "/api/auth/login", null,
                Map.of("userName", username, "password", "password"))).path("mfaChallenge").asString();
        assertThat(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", waiting, "factor", "recovery", "code", original.get(1).asString())).statusCode()).isEqualTo(400);
        var replacement = data(call("POST", "/api/account/security/mfa/totp/recovery-codes", actor,
                Map.of("currentPassword", "password", "code", "359152")));
        assertThat(replacement.path("recoveryCodes").size()).isEqualTo(12);
        assertThat(replacement.path("requiresLogin").asBoolean()).isFalse();
        assertThat(call("GET", "/api/account/info", actor, null).statusCode()).isEqualTo(200);
        String fresh = data(call("POST", "/api/auth/login", null,
                Map.of("userName", username, "password", "password"))).path("mfaChallenge").asString();
        String recovered = data(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", fresh, "factor", "recovery", "code", replacement.path("recoveryCodes").get(0).asString())))
                .path("token").asString();
        assertThat(data(call("GET", "/api/account/security/status", recovered, null)).path("recoveryRemaining").asInt()).isEqualTo(11);
    }

    @Test void administratorRecoveryIsGlobalButStillProtectsTheOwner() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String org = data(call("POST", "/api/organization", owner,
                Map.of("parentId", root, "code", "SEC_LOCAL", "name", "Security local", "sort", 0))).asString();
        String otherOrg = data(call("POST", "/api/organization", owner,
                Map.of("parentId", root, "code", "SEC_OTHER", "name", "Security other", "sort", 0))).asString();
        String permission = permission("system:account:reset-totp");
        String localRole = role("SEC_LOCAL", "ORG", List.of(permission));
        String queryRole = role("SEC_QUERY", "ALL", List.of(permission("system:account:query")));
        String emptyRole = role("SEC_EMPTY", "ALL", List.of());
        String allRole = role("SEC_ALL", "ALL", List.of(permission));
        account("security-manager", org, List.of(localRole, queryRole));
        account("security-empty", org, List.of(emptyRole));
        account("security-all-manager", org, List.of(allRole));
        String local = account("security-local-target", org, List.of());
        String outside = account("security-outside-target", otherOrg, List.of());
        String actor = login("security-manager", "password");
        Map<String, Object> declaration = Map.of("reason", "Verified in person", "identityVerified", true);
        assertThat(call("PUT", recoveryPath(local), actor, declaration).statusCode()).isEqualTo(200);
        assertThat(call("PUT", recoveryPath(outside), actor, declaration).statusCode()).isEqualTo(200);
        assertThat(call("PUT", recoveryPath(local), login("security-empty", "password"), declaration).statusCode()).isEqualTo(403);
        String ownerId = data(call("GET", "/api/account/info", owner, null)).path("accountId").asString();
        assertThat(call("PUT", recoveryPath(ownerId), login("security-all-manager", "password"), declaration).statusCode()).isEqualTo(403);
        assertThat(call("PUT", recoveryPath(ownerId), owner, declaration).statusCode()).isEqualTo(403);
        String emailPath = "/api/account/" + local + "/security/mfa/email/disable";
        assertThat(call("PUT", emailPath, actor, declaration).statusCode()).isEqualTo(403);
        assertThat(call("GET", "/api/account/info", owner, null).statusCode()).isEqualTo(200);
    }

    @Test void securityEmailHasIndependentPermissionAndProtectsTheBootstrapAccount() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String local = data(call("POST", "/api/organization", owner,
                Map.of("parentId", root, "code", "EMAIL_LOCAL", "name", "Email local", "sort", 0))).asString();
        String other = data(call("POST", "/api/organization", owner,
                Map.of("parentId", root, "code", "EMAIL_OUTSIDE", "name", "Email outside", "sort", 0))).asString();
        String email = permission("system:account:manage-security-email");
        String scoped = role("EMAIL_SCOPE", "ORG", List.of(email));
        String editor = role("EMAIL_PROFILE", "ALL", List.of(permission("system:account:update")));
        account("email-manager", local, List.of(scoped, editor));
        account("email-editor", local, List.of(editor));
        String id = account("email-local", local, List.of());
        String outside = account("email-outside", other, List.of());
        String manager = login("email-manager", "password"), profile = login("email-editor", "password");
        String path = "/api/account/" + id + "/security/email";
        var input = Map.of("email", "managed@example.test", "securityVersion", 0);
        assertThat(call("PUT", path, profile, input).statusCode()).isEqualTo(403);
        assertThat(call("PUT", "/api/account/" + outside + "/security/email", manager,
                Map.of("email", "outside@example.test", "securityVersion", 0)).statusCode()).isEqualTo(200);
        String ownerId = data(call("GET", "/api/account/info", owner, null)).path("accountId").asString();
        assertThat(call("PUT", "/api/account/" + ownerId + "/security/email", owner, input).statusCode()).isEqualTo(403);
        data(call("PUT", "/api/account/" + id + "/status", owner, Map.of("enabled", false)));
        var saved = call("PUT", path, manager, input);
        assertThat(saved.headers().firstValue("Cache-Control")).contains("no-store");
        long version = data(saved).path("securityVersion").asLong();
        assertThat(data(call("GET", "/api/account/" + id + "/detail-card", owner, null)).path("security")
                .path("securityEmail").asString()).isEqualTo("managed@example.test");
        data(call("PUT", path, manager, json.createObjectNode().putNull("email").put("securityVersion", version)));
    }

    String permission(String code) throws Exception {
        for (var node : data(call("GET", "/api/role/permission-options", owner, null)))
            if (node.path("authMark").asString().equals(code)) return node.path("id").asString();
        throw new AssertionError("Permission missing: " + code);
    }
    String role(String code, String scope, List<String> menu) throws Exception {
        return configuredRole((method, path, body) -> data(call(method, path, owner, body)),
                code, code, scope, List.of(), menu);
    }
    String account(String name, String org, List<String> roles) throws Exception {
        return data(call("POST", "/api/account", owner,
                Map.of("username", name, "password", "password", "organizationId", org, "roleIds", roles))).asString();
    }
    static String recoveryPath(String account) { return "/api/account/" + account + "/security/mfa/totp/disable"; }

    /** Drop the response after the public upstream has committed, without retaining its sensitive body. */
    void discardSuccessfulResponse(String method, String path, String access, Object body) throws Exception {
        var proxy = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var finished = new java.util.concurrent.CountDownLatch(1);
        var status = new java.util.concurrent.atomic.AtomicInteger();
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        proxy.createContext("/", exchange -> {
            requests.incrementAndGet();
            try {
                var upstream = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .timeout(Duration.ofSeconds(30)).header("Authorization", access)
                        .header("Content-Type", "application/json").header("X-Freesia-CSRF", "1")
                        .method(method, HttpRequest.BodyPublishers.ofByteArray(exchange.getRequestBody().readAllBytes())).build();
                status.set(client.send(upstream, HttpResponse.BodyHandlers.discarding()).statusCode());
            } catch (Exception error) {
                failure.set(error);
            } finally {
                exchange.close();
                finished.countDown();
            }
        });
        proxy.start();
        try (var socket = new java.net.Socket("127.0.0.1", proxy.getAddress().getPort())) {
            socket.setSoTimeout(30000);
            byte[] payload = json.writeValueAsBytes(body);
            String headers = method + " / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\nContent-Length: "
                    + payload.length + "\r\n\r\n";
            socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(payload);
            socket.getOutputStream().flush();
            assertThat(socket.getInputStream().read()).as("The downstream receives neither success headers nor recovery codes").isEqualTo(-1);
            assertThat(finished.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(failure.get()).isNull();
            assertThat(requests.get()).as("No transport retry replays the mutation").isOne();
            assertThat(status.get()).as("The upstream completed before the response was dropped").isEqualTo(200);
        } finally {
            proxy.stop(0);
        }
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
