package com.freesia.system.iam;

import com.freesia.system.SystemTestApplication;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import com.freesia.common.audit.OperationAudit;
import com.freesia.common.audit.LoginAudit;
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
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static com.freesia.system.RoleHttpFixture.configuredRole;
import static org.assertj.core.api.Assertions.assertThat;

/** S1: real HTTP and infrastructure; TOTP expectations are the independent RFC 6238 SHA1 vector. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "freesia.web.trusted-proxies[0]=127.0.0.1/32", "freesia.web.trusted-proxies[1]=::1/128",
        "freesia.iam.security.keys.current=test",
        "freesia.iam.security.keys.versions.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import({SecurityLoginHttpTest.Vector.class, SecurityTestPeer.VectorTime.class})
class SecurityLoginHttpTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("security_login").withUsername("freesia").withPassword("test-only");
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
    @TestConfiguration static class Vector {
        static volatile String failedTarget;
        static volatile String failedAction = "iam:security:totp-disable";
        static volatile String failedLogin;
        static volatile String heldLogin;
        static volatile java.util.concurrent.CountDownLatch entered;
        static volatile java.util.concurrent.CountDownLatch release;
        @EventListener void loginBarrier(LoginAudit audit) throws InterruptedException {
            if (!audit.success()) return;
            if (audit.username().equals(failedLogin)) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            if (audit.username().equals(heldLogin)) {
                entered.countDown();
                if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Barrier timed out");
            }
        }
        @EventListener void failSuccessfulSecurityAudit(OperationAudit audit) {
            if (audit.success() && audit.targetId().equals(failedTarget) && audit.action().equals(failedAction))
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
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
    @org.springframework.beans.factory.annotation.Autowired org.springframework.core.env.ConfigurableEnvironment environment;
    @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
    SecurityTestPeer peer;
    int peerPort;

    @BeforeAll void initialize() throws Exception {
        Path secret = temporary.resolve("bootstrap-secret");
        Files.writeString(secret, "login-owner-password");
        Path output = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=login-owner",
                "--password-file=" + secret, "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(), "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + VALKEY.getHost(), "--spring.data.redis.port=" + VALKEY.getMappedPort(6379));
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        owner = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "login-owner", "password", "login-owner-password"))).path("token").asString();
        peer = SecurityTestPeer.start(POSTGRES, VALKEY, temporary);
        peerPort = peer.port();
    }
    @org.junit.jupiter.api.AfterAll void stopPeer() throws Exception {
        if (peer != null) peer.close();
    }

    @Test void passwordOnlyCreatesARestrictedChallengeAndEachTotpStepCanSucceedOnceAcrossPurposes() throws Exception {
        var codes = bind("login-totp");
        var pending = call("POST", "/api/auth/login", null, Map.of("userName", "login-totp", "password", "verbatim password "));
        var challenge = data(pending);
        assertThat(challenge.path("token").isMissingNode()).isTrue();
        assertThat(pending.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(challenge.path("mfaMethods").toString()).contains("totp", "recovery");
        String ticket = challenge.path("mfaChallenge").asString();
        assertThat(call("GET", "/api/account/info", ticket, null).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", ticket, "factor", "totp", "code", "287082")).statusCode()).isEqualTo(400);
        var signed = call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", ticket, "factor", "totp", "code", "755224"));
        String token = data(signed).path("token").asString();
        assertThat(token).isNotBlank();
        assertThat(signed.headers().allValues("Set-Cookie").toString()).contains("HttpOnly");
        assertThat(call("GET", "/api/account/info", token, null).statusCode()).isEqualTo(200);
        assertThat(call("POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", ticket, "factor", "recovery", "code", codes.getFirst())).statusCode()).isEqualTo(400);
    }

    @Test void twoInstancesCanAcceptOnlyOneChallengeForTheSameTotpStep() throws Exception {
        String username = "login-shared-step";
        bind(username);
        // Binding consumed step 1. Prove the peer accepts step 2 before racing on step 0.
        assertThat(data(totpAt(peerPort, challenge(username), "359152")).path("token").asString()).isNotBlank();
        String first = challenge(username);
        String second = challenge(username);
        assertThat(first).isNotEqualTo(second);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var start = new java.util.concurrent.CyclicBarrier(2);
            var local = pool.submit(() -> {
                start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return totpAt(port, first, "755224");
            });
            var remote = pool.submit(() -> {
                start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return totpAt(peerPort, second, "755224");
            });
            var responses = List.of(local.get(), remote.get());
            assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 400);
            for (var response : responses) {
                if (response.statusCode() == 200) assertThat(data(response).path("token").asString()).isNotBlank();
                else assertReplayed(response);
            }
        }
        for (int server : List.of(port, peerPort)) assertReplayed(totpAt(server, challenge(username), "755224"));
    }

    private void assertReplayed(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(json.readTree(response.body()).path("code").asInt()).isEqualTo(10106);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    }

    private HttpResponse<String> totpAt(int server, String challenge, String code) throws Exception {
        return callAt(server, "POST", "/api/auth/mfa/challenge/verify", null,
                Map.of("challenge", challenge, "factor", "totp", "code", code), null);
    }

    @Test void bothInstancesReevaluateAnExistingMfaFailureWhenTheThresholdChanges() throws Exception {
        String username = "login-live-policy";
        bind(username);
        assertReplayed(totpAt(peerPort, challenge(username), "287082"));
        String pending = challenge(username);
        try {
            mfaLimit(port, 1);
            for (int server : List.of(port, peerPort)) {
                var paused = totpAt(server, pending, "755224");
                assertThat(paused.statusCode()).isEqualTo(429);
                assertThat(json.readTree(paused.body()).path("code").asInt()).isEqualTo(10021);
                assertThat(paused.headers().allValues("Set-Cookie")).isEmpty();
            }
            mfaLimit(peerPort, 5);
            assertThat(data(totpAt(port, pending, "755224")).path("token").asString()).isNotBlank();
        } finally {
            mfaLimit(port, 5);
        }
    }

    private void mfaLimit(int server, int attempts) throws Exception {
        data(callAt(server, "PUT", "/api/settings/verification-settings/login-mfa", owner,
                Map.of("maxAttempts", attempts, "windowSeconds", 900, "recoverySeconds", 900), null));
    }

    @Test void aRecoveryCodeIsConsumedOnceWithoutDisablingTotpAndRequiresANewPasswordChallenge() throws Exception {
        var codes=bind("login-recovery");
        String first=challenge("login-recovery");
        var body=Map.of("challenge",first,"factor","recovery","code",codes.getFirst());
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var requests=pool.invokeAll(List.of(
                    (java.util.concurrent.Callable<HttpResponse<String>>)()->call("POST","/api/auth/mfa/challenge/verify",null,body),
                    ()->call("POST","/api/auth/mfa/challenge/verify",null,body)));
            var responses=List.of(requests.get(0).get(),requests.get(1).get());
            assertThat(responses.stream().map(HttpResponse::statusCode).sorted().toList()).containsExactly(200,400);
            String token=data(responses.stream().filter(r->r.statusCode()==200).findFirst().orElseThrow()).path("token").asString();
            var state=data(call("GET","/api/account/security/status",token,null));
            assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
            assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(11);
            assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",challenge("login-recovery"),"factor","recovery","code",codes.getFirst())).statusCode()).isEqualTo(400);
        } finally { pool.shutdownNow(); }
    }

    @Test void recoveryCodesAreOnlyForLoginAndCannotReplaceAnAuthenticator() throws Exception {
        String username = "login-no-rebind";
        var codes = bind(username);
        for (String action : List.of("provision", "confirm", "cancel")) {
            assertThat(call("POST", "/api/auth/mfa/totp/lost/" + action, null, Map.of()).statusCode()).isEqualTo(404);
        }
        String actor = data(recoverySession(username, "verbatim password ", codes.getFirst())).path("token").asString();
        assertThat(call("PUT", "/api/account/security/mfa/totp/rebind", actor, Map.of()).statusCode()).isEqualTo(404);
        assertThat(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("mode", "rebind", "code", "755224")).statusCode()).isEqualTo(400);
        assertThat(call("POST", "/api/account/security/mfa/totp/provision", actor,
                Map.of("mode", "enable", "currentPassword", "verbatim password ")).statusCode()).isEqualTo(409);
        var state = data(call("GET", "/api/account/security/status", actor, null));
        assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
        assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(11);
    }

    @Test void administratorRecoveryRequiresAReasonAndIdentityDeclarationAndInvalidatesPendingChallenges() throws Exception {
        bind("login-admin-reset");
        var listed=data(call("GET","/api/account/list?username=login-admin-reset",owner,null));
        String id=listed.path("records").get(0).path("accountId").asString();
        String pending=challenge("login-admin-reset");
        String endpoint="/api/account/"+id+"/security/mfa/totp/disable";
        assertThat(call("PUT",endpoint,owner,Map.of("reason","verified offline","identityVerified",false)).statusCode()).isEqualTo(400);
        assertThat(call("PUT",endpoint,owner,Map.of("reason"," ","identityVerified",true)).statusCode()).isEqualTo(400);
        var ordinary=data(call("POST","/api/account",owner,Map.of("username","recovery-ordinary","password","ordinary","roleIds",List.of())));
        String ordinaryToken=login("recovery-ordinary","ordinary");
        assertThat(call("PUT",endpoint,ordinaryToken,Map.of("reason","verified offline","identityVerified",true)).statusCode()).isEqualTo(403);
        data(call("PUT",endpoint,owner,Map.of("reason","Identity verified in person","identityVerified",true)));
        assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",pending,"factor","totp","code","755224")).statusCode()).isEqualTo(400);
        String signed=login("login-admin-reset","verbatim password ");
        assertThat(signed).isNotBlank();
        assertThat(data(call("GET","/api/account/security/status",signed,null)).path("mfa").path("totp").asBoolean()).isFalse();
    }

    @Test void selfDisableKeepsOnlyTheCurrentSessionAndItsOriginalRefreshDeadline() throws Exception {
        var codes=bind("totp-self-disable");
        var first=recoverySession("totp-self-disable","verbatim password ",codes.get(0));
        var second=recoverySession("totp-self-disable","verbatim password ",codes.get(1));
        var initial=data(first);
        String token=initial.path("token").asString();
        var change=data(call("PUT","/api/account/security/mfa/totp/disable",token,
                Map.of("currentPassword","verbatim password ","code","755224")));
        assertThat(change.path("requiresLogin").isBoolean()).isTrue();
        assertThat(change.path("requiresLogin").asBoolean()).isFalse();
        assertSessionRevoked(second);
        data(callAt(peerPort,"GET","/api/account/info",token,null,null));
        var rotated=data(callAt(peerPort,"POST","/api/auth/refresh",null,null,cookie(first)));
        assertThat(rotated.path("sessionId")).isEqualTo(initial.path("sessionId"));
        assertThat(rotated.path("sessionExpiresAt")).isEqualTo(initial.path("sessionExpiresAt"));
    }

    @Test void disableAuditRollbackPreservesRemainingRecoveryCodesWithoutRestoringRevokedSessions() throws Exception {
        String username="disable-audit-rollback";
        String auditPermission=data(call("GET","/api/role/permission-options",owner,null)).valueStream()
                .filter(option -> "system:log:operation:query".equals(option.path("authMark").asString()))
                .findFirst().orElseThrow().path("id").asString();
        String auditRole=configuredRole((method, path, body) -> data(call(method, path, owner, body)),
                "DISABLE_AUDIT_READER", "Disable audit reader", "ALL", List.of(), List.of(auditPermission));
        var codes=bind(username,auditRole);
        var first=recoverySession(username,"verbatim password ",codes.get(0));
        var second=recoverySession(username,"verbatim password ",codes.get(1));
        String id=data(call("GET","/api/account/info",data(first).path("token").asString(),null))
                .path("accountId").asString();
        Vector.failedTarget=id;
        HttpResponse<String> rejected;
        try {
            rejected=call("PUT","/api/account/security/mfa/totp/disable",data(first).path("token").asString(),
                    Map.of("currentPassword","verbatim password ","code","755224"));
            assertThat(rejected.statusCode()).isEqualTo(503);
            assertThat(rejected.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(json.readTree(rejected.body()).path("data").isNull()).isTrue();
        } finally { Vector.failedTarget=null; }
        data(callAt(peerPort,"GET","/api/account/info",data(first).path("token").asString(),null,null));
        assertSessionRevoked(second);
        var recovered=recoverySession(username,"verbatim password ",codes.get(2));
        var state=data(call("GET","/api/account/security/status",data(recovered).path("token").asString(),null));
        assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
        assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(9);
        var audits=data(call("GET","/api/log/operation/observations?targetId="+id,
                data(recovered).path("token").asString(),null));
        String trace=rejected.headers().firstValue("X-Trace-Id").orElseThrow();
        var failures=audits.valueStream().filter(row -> trace.equals(row.path("traceId").asString())).toList();
        assertThat(failures).hasSize(1);
        assertThat(failures.getFirst().path("action").asString()).isEqualTo("iam:security:totp-disable");
        assertThat(failures.getFirst().path("success").asBoolean()).isFalse();
        assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
    }

    @Test void realMfaSessionsStayIndependentAcrossInstancesAndShareRotationAndRevocation() throws Exception {
        var codes=bind("login-peer");
        String first=challenge("login-peer");
        String second=data(callAt(peerPort,"POST","/api/auth/login",null,
                Map.of("userName","login-peer","password","verbatim password "),null)).path("mfaChallenge").asString();
        var deviceA=call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",first,"factor","recovery","code",codes.get(0)));
        var deviceB=callAt(peerPort,"POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",second,"factor","recovery","code",codes.get(1)),null);
        var a=data(deviceA);
        var b=data(deviceB);
        assertThat(a.path("sessionId").asString()).isNotEqualTo(b.path("sessionId").asString());
        var rotated=callAt(peerPort,"POST","/api/auth/refresh",null,null,cookie(deviceA));
        assertThat(data(rotated).path("sessionExpiresAt")).isEqualTo(a.path("sessionExpiresAt"));
        assertThat(data(rotated).path("sessionId")).isEqualTo(a.path("sessionId"));
        assertThat(call("GET","/api/account/info",b.path("token").asString(),null).statusCode()).isEqualTo(200);
        var current=data(call("GET","/api/account/info",data(rotated).path("token").asString(),null));
        data(call("PUT","/api/account/"+current.path("accountId").asString()+"/security/mfa/totp/disable",owner,
                Map.of("reason","Verified both devices in person","identityVerified",true)));
        for (var device:List.of(rotated,deviceB)) {
            assertThat(callAt(peerPort,"GET","/api/account/info",data(device).path("token").asString(),null,null).statusCode()).isEqualTo(401);
            assertThat(callAt(peerPort,"POST","/api/auth/refresh",null,null,cookie(device)).statusCode()).isEqualTo(401);
        }
    }

    @Test void recoveryRegenerationDuringMfaActivationInvalidatesThePendingLoginButKeepsExistingSessions() throws Exception {
        var codes=bind("login-activation-race");
        var established=data(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",challenge("login-activation-race"),"factor","recovery","code",codes.get(0))));
        String token=established.path("token").asString();
        String pending=challenge("login-activation-race");
        Vector.heldLogin="login-activation-race";
        Vector.entered=new java.util.concurrent.CountDownLatch(1);
        Vector.release=new java.util.concurrent.CountDownLatch(1);
        try (var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var completing=executor.submit(()->call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",pending,"factor","recovery","code",codes.get(1))));
            assertThat(Vector.entered.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var fresh=data(call("POST","/api/account/security/mfa/totp/recovery-codes",token,
                    Map.of("currentPassword","verbatim password ","code","755224")));
            assertThat(fresh.path("recoveryCodes").size()).isEqualTo(12);
            Vector.release.countDown();
            var denied=completing.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(denied.statusCode()).isEqualTo(400);
            assertThat(denied.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(call("GET","/api/account/info",token,null).statusCode()).isEqualTo(200);
        } finally { Vector.release.countDown(); Vector.heldLogin=null; }
    }

    @Test void failedMfaLoginAuditIssuesNoCredentialsAndPreservesOtherSessions() throws Exception {
        var codes=bind("login-audit-failure");
        var established=data(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",challenge("login-audit-failure"),"factor","recovery","code",codes.get(0))));
        Vector.failedLogin="login-audit-failure";
        try {
            var failed=call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",challenge("login-audit-failure"),"factor","recovery","code",codes.get(1)));
            assertThat(failed.statusCode()).isEqualTo(503);
            assertThat(failed.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(call("GET","/api/account/info",established.path("token").asString(),null).statusCode()).isEqualTo(200);
        } finally { Vector.failedLogin=null; }
        assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",challenge("login-audit-failure"),"factor","recovery","code",codes.get(2))).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings={"self-password","admin-password","admin-totp"})
    void securityChangesRejectAnAlreadyVerifiedFactorBeforeSessionActivation(String change) throws Exception {
        String username="activation-"+change;
        var codes=bind(username);
        var first=recoverySession(username,"verbatim password ",codes.get(0));
        var second=recoverySession(username,"verbatim password ",codes.get(1));
        String access=data(first).path("token").asString();
        String id=data(call("GET","/api/account/info",access,null)).path("accountId").asString();
        String waiting=challenge(username), completing=challenge(username);
        String currentPassword="verbatim password ";
        Vector.heldLogin=username;
        Vector.entered=new java.util.concurrent.CountDownLatch(1);
        Vector.release=new java.util.concurrent.CountDownLatch(1);
        try (var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var signing=executor.submit(()->call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",completing,"factor","recovery","code",codes.get(2))));
            assertThat(Vector.entered.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            switch (change) {
                case "self-password" -> {
                    currentPassword="replacement raw password ";
                    data(call("PUT","/api/account/security/password",access,Map.of(
                            "currentPassword","verbatim password ","newPassword",currentPassword,
                            "confirmPassword",currentPassword,"factor","totp","code","755224")));
                }
                case "admin-password" -> {
                    currentPassword="replacement raw password ";
                    data(call("PUT","/api/account/"+id+"/security/password",owner,Map.of("newPassword",currentPassword)));
                }
                case "admin-totp" -> data(call("PUT","/api/account/"+id+"/security/mfa/totp/disable",owner,
                        Map.of("reason","Verified the test account owner","identityVerified",true)));
                default -> throw new AssertionError(change);
            }
            assertSessionRevoked(first);
            assertSessionRevoked(second);
            Vector.release.countDown();
            var denied=signing.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(denied.statusCode()).as(change).isEqualTo(400);
            assertThat(denied.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(json.readTree(denied.body()).path("data").isNull()).isTrue();
            assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",waiting,"factor","recovery","code",codes.get(4))).statusCode()).isEqualTo(400);
        } finally { Vector.release.countDown(); Vector.heldLogin=null; }
        String fresh="admin-totp".equals(change) ? login(username,currentPassword)
                : data(recoverySession(username,currentPassword,codes.get(4))).path("token").asString();
        assertThat(fresh).isNotBlank();
        assertThat(data(call("GET","/api/account/security/status",fresh,null)).path("mfa").path("totp").asBoolean())
                .isEqualTo(!"admin-totp".equals(change));
        assertSessionRevoked(first);
        assertSessionRevoked(second);
        assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({"self-password,true","self-password,false","admin-password,true","admin-password,false",
            "admin-totp,true","admin-totp,false"})
    void securityChangesAndOldRefreshRespectBothAccountLockOrders(String change,boolean refreshFirst) throws Exception {
        String username="refresh-"+change+"-"+refreshFirst;
        var codes=bind(username);
        var device=recoverySession(username,"verbatim password ",codes.get(0));
        var acting=recoverySession(username,"verbatim password ",codes.get(1));
        String access=data(acting).path("token").asString();
        String id=data(call("GET","/api/account/info",access,null)).path("accountId").asString();
        java.util.concurrent.Callable<HttpResponse<String>> changing=switch (change) {
            case "self-password" -> ()->call("PUT","/api/account/security/password",access,Map.of(
                    "currentPassword","verbatim password ","newPassword","replacement password ",
                    "confirmPassword","replacement password ","factor","totp","code","755224"));
            case "admin-password" -> ()->call("PUT","/api/account/"+id+"/security/password",owner,
                    Map.of("newPassword","replacement password "));
            case "admin-totp" -> ()->call("PUT","/api/account/"+id+"/security/mfa/totp/disable",owner,
                    Map.of("reason","Verified the test account owner","identityVerified",true));
            default -> throw new AssertionError(change);
        };
        java.util.concurrent.Callable<HttpResponse<String>> refreshing=
                ()->callAt(peerPort,"POST","/api/auth/refresh",null,null,cookie(device));
        try (var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<HttpResponse<String>> first,second;
            try (var connection=POSTGRES.createConnection("")) {
                connection.setAutoCommit(false);
                try (var statement=connection.prepareStatement("SELECT id FROM freesia.sys_account WHERE id=?::uuid FOR UPDATE")) {
                    statement.setString(1,id); statement.executeQuery().close();
                }
                first=executor.submit(refreshFirst ? refreshing : changing);
                awaitAccountLocks(1);
                second=executor.submit(refreshFirst ? changing : refreshing);
                awaitAccountLocks(2);
                connection.commit();
            }
            var rotated=(refreshFirst ? first : second).get(15,java.util.concurrent.TimeUnit.SECONDS);
            data((refreshFirst ? second : first).get(15,java.util.concurrent.TimeUnit.SECONDS));
            assertThat(rotated.statusCode()).as(change+", refreshFirst="+refreshFirst).isEqualTo(refreshFirst ? 200 : 401);
            if (refreshFirst) assertSessionRevoked(rotated);
            else assertThat(rotated.headers().allValues("Set-Cookie")).isEmpty();
        }
        assertSessionRevoked(device);
        assertSessionRevoked(acting);
        assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
    }

    void awaitAccountLocks(int count) throws Exception {
        long deadline=System.nanoTime()+Duration.ofSeconds(5).toNanos();
        while (System.nanoTime()<deadline) {
            long waiting=jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock' "
                    +"AND query LIKE 'SELECT enabled,deleted,session_version,password_hash%FOR UPDATE%'")
                    .query(Long.class).single();
            if (waiting>=count) return;
            Thread.sleep(10);
        }
        throw new AssertionError("Requests did not reach the real account row lock: "+count);
    }

    @Test void unavailableFailureAuditReturns503WithoutIssuingCredentials() throws Exception {
        var codes=bind("failure-audit-unavailable");
        String pending=challenge("failure-audit-unavailable");
        jdbc.sql("""
                CREATE FUNCTION freesia.reject_failed_login_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.result=0 THEN RAISE EXCEPTION 'failed login audit unavailable'; END IF;
                    RETURN NEW;
                END $$
                """).update();
        jdbc.sql("CREATE TRIGGER reject_failed_login_audit BEFORE INSERT ON freesia.sys_login_log "
                + "FOR EACH ROW EXECUTE FUNCTION freesia.reject_failed_login_audit()").update();
        try {
            var rejected=call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",pending,"factor","recovery","code","invalid"));
            assertThat(rejected.statusCode()).isEqualTo(503);
            assertThat(json.readTree(rejected.body()).path("code").asInt()).isEqualTo(503);
            assertThat(rejected.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
        } finally {
            jdbc.sql("DROP TRIGGER reject_failed_login_audit ON freesia.sys_login_log").update();
            jdbc.sql("DROP FUNCTION freesia.reject_failed_login_audit()").update();
        }
        assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",pending,"factor","recovery","code",codes.get(0))).statusCode()).isEqualTo(200);
    }

    @Test void changingChallengeOrFactorDoesNotClearTheAccountAndSourceFailureCount() throws Exception {
        var codes=bind("login-shared-failures");
        for (int i=0;i<5;i++) {
            var input=Map.of("challenge",challenge("login-shared-failures"),"factor",i%2==0?"totp":"recovery","code","000000");
            assertThat(verifyFrom(input,"192.0.2.45").statusCode()).isEqualTo(400);
        }
        String pending=challenge("login-shared-failures");
        var correct=Map.of("challenge",pending,"factor","recovery","code",codes.get(0));
        assertThat(verifyFrom(correct,"192.0.2.45").statusCode()).isEqualTo(429);
        assertThat(verifyFrom(correct,"192.0.2.46").statusCode()).isEqualTo(200);
    }

    @Test void administratorPasswordResetKeepsMfaRequiredAndRejectsTheOldChallenge() throws Exception {
        var codes=bind("login-password-reset");
        String pending=challenge("login-password-reset");
        String id=data(call("GET","/api/account/list?username=login-password-reset",owner,null))
                .path("records").get(0).path("accountId").asString();
        data(call("PUT","/api/account/"+id+"/security/password",owner,Map.of("newPassword","new raw password ")));
        assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",pending,"factor","recovery","code",codes.get(0))).statusCode()).isEqualTo(400);
        var response=call("POST","/api/auth/login",null,Map.of("userName","login-password-reset","password","new raw password "));
        var changed=data(response);
        assertThat(changed.path("mfaMethods").toString()).contains("totp","recovery");
        assertThat(changed.path("token").isMissingNode()).isTrue();
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        var signed=data(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",changed.path("mfaChallenge").asString(),"factor","recovery","code",codes.get(0))));
        assertThat(data(call("GET","/api/account/security/status",signed.path("token").asString(),null))
                .path("lastPasswordChangeAt").asString()).endsWith("Z");
    }

    @Test void anUnavailableValkeyCannotTurnAnMfaProofIntoCredentials() throws Exception {
        var codes=bind("login-valkey-failure");
        var input=Map.of("challenge",challenge("login-valkey-failure"),"factor","recovery","code",codes.get(0));
        VALKEY.getDockerClient().pauseContainerCmd(VALKEY.getContainerId()).exec();
        try {
            var denied=call("POST","/api/auth/mfa/challenge/verify",null,input);
            assertThat(denied.statusCode()).isEqualTo(503);
            assertThat(denied.headers().allValues("Set-Cookie")).isEmpty();
        } finally { VALKEY.getDockerClient().unpauseContainerCmd(VALKEY.getContainerId()).exec(); }
        assertThat(call("POST","/api/auth/mfa/challenge/verify",null,input).statusCode()).isEqualTo(200);
    }

    @Test void administratorResetAuditRollbackStillRequiresTotpAndNeverRestoresRevokedSessions() throws Exception {
        var codes=bind("mfa-reset-rollback");
        var first=recoverySession("mfa-reset-rollback","verbatim password ",codes.get(0));
        var second=recoverySession("mfa-reset-rollback","verbatim password ",codes.get(1));
        String id=data(call("GET","/api/account/info",data(first).path("token").asString(),null)).path("accountId").asString();
        String endpoint="/api/account/"+id+"/security/password";
        assertThat(call("PUT",endpoint,owner,Map.of("newPassword"," ")).statusCode()).isEqualTo(400);
        assertThat(call("GET","/api/account/info",data(first).path("token").asString(),null).statusCode()).isEqualTo(200);
        Vector.failedTarget=id;
        Vector.failedAction="system:account:reset-password";
        HttpResponse<String> rejected;
        try {
            rejected=call("PUT",endpoint,owner,Map.of("newPassword","replacement password "));
            assertThat(rejected.statusCode()).isEqualTo(503);
        } finally { Vector.failedTarget=null; Vector.failedAction="iam:security:totp-disable"; }
        assertSessionRevoked(first); assertSessionRevoked(second);
        assertThat(call("POST","/api/auth/login",null,
                Map.of("userName","mfa-reset-rollback","password","replacement password ")).statusCode()).isEqualTo(400);
        var recovered=recoverySession("mfa-reset-rollback","verbatim password ",codes.get(2));
        var state=data(call("GET","/api/account/security/status",data(recovered).path("token").asString(),null));
        assertThat(state.path("mfa").path("totp").asBoolean()).isTrue();
        assertThat(state.path("recoveryRemaining").asInt()).isEqualTo(9);
        var audits=data(call("GET","/api/log/operation/observations?targetId="+id,owner,null));
        String failedTrace=rejected.headers().firstValue("X-Trace-Id").orElseThrow();
        var failedAudits=audits.valueStream().filter(row -> row.path("traceId").asString().equals(failedTrace)).toList();
        assertThat(failedAudits).hasSize(1);
        assertThat(failedAudits.getFirst().path("action").asString()).isEqualTo("system:account:reset-password");
        assertThat(failedAudits.getFirst().path("success").asBoolean()).isFalse();
        assertThat(failedAudits.getFirst().path("outcomeCode").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        data(call("PUT",endpoint,owner,Map.of("newPassword","replacement password ")));
        assertSessionRevoked(first); assertSessionRevoked(second); assertSessionRevoked(recovered);
        data(recoverySession("mfa-reset-rollback","replacement password ",codes.get(3)));
        assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
    }

    @Test void administratorResetValkeyTimeoutPreservesTheCommittedPasswordAndMfaRequirement() throws Exception {
        var codes=bind("mfa-reset-valkey");
        var device=recoverySession("mfa-reset-valkey","verbatim password ",codes.get(0));
        String id=data(call("GET","/api/account/info",data(device).path("token").asString(),null)).path("accountId").asString();
        String endpoint="/api/account/"+id+"/security/password";
        boolean paused=false;
        try (var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            try (var connection=POSTGRES.createConnection("")) {
                connection.setAutoCommit(false);
                try (var statement=connection.prepareStatement("SELECT id FROM freesia.sys_account WHERE id=?::uuid FOR UPDATE")) {
                    statement.setString(1,id); statement.executeQuery().close();
                }
                var resetting=executor.submit(() -> call("PUT",endpoint,owner,Map.of("newPassword","replacement password ")));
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
                assertThat(resetting.get(20,java.util.concurrent.TimeUnit.SECONDS).statusCode()).isEqualTo(503);
            } finally {
                if (paused) VALKEY.getDockerClient().unpauseContainerCmd(VALKEY.getContainerId()).exec();
            }
        }
        var recovered=recoverySession("mfa-reset-valkey","verbatim password ",codes.get(1));
        assertThat(call("POST","/api/auth/login",null,
                Map.of("userName","mfa-reset-valkey","password","replacement password ")).statusCode()).isEqualTo(400);
        data(call("PUT",endpoint,owner,Map.of("newPassword","replacement password ")));
        assertSessionRevoked(device); assertSessionRevoked(recovered);
        data(recoverySession("mfa-reset-valkey","replacement password ",codes.get(2)));
        assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
    }

    HttpResponse<String> recoverySession(String username,String password,String recovery) throws Exception {
        var response=call("POST","/api/auth/login",null,Map.of("userName",username,"password",password));
        var pending=data(response);
        assertThat(pending.path("token").isMissingNode()).isTrue();
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(pending.path("mfaMethods").toString()).contains("totp","recovery");
        var signed=call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",pending.path("mfaChallenge").asString(),"factor","recovery","code",recovery));
        data(signed);
        return signed;
    }
    void assertSessionRevoked(HttpResponse<String> device) throws Exception {
        assertThat(callAt(peerPort,"GET","/api/account/info",data(device).path("token").asString(),null,null).statusCode()).isEqualTo(401);
        assertThat(callAt(peerPort,"POST","/api/auth/refresh",null,null,cookie(device)).statusCode()).isEqualTo(401);
    }

    @Test void anUnavailableEncryptionKeyDoesNotDisableTotpOrBlockAnExistingRecoveryCode() throws Exception {
        var codes=bind("login-key-failure");
        String pending=challenge("login-key-failure");
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("test-key-outage",
                Map.of("freesia.iam.security.keys.versions.test","unavailable")));
        try {
            var denied=call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",pending,"factor","totp","code","755224"));
            assertThat(denied.statusCode()).isEqualTo(503);
            assertThat(denied.headers().allValues("Set-Cookie")).isEmpty();
            var recovered=data(call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",pending,"factor","recovery","code",codes.get(0))));
            var status=data(call("GET","/api/account/security/status",recovered.path("token").asString(),null));
            assertThat(status.path("mfa").path("totp").asBoolean()).isTrue();
            assertThat(status.path("recoveryRemaining").asInt()).isEqualTo(11);
        } finally { environment.getPropertySources().remove("test-key-outage"); }
    }

    @Test void disablingAndReenablingARealMfaAccountDoesNotRestoreOldSessionsOrProofs() throws Exception {
        var codes=bind("login-lifecycle");
        var device=call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",challenge("login-lifecycle"),"factor","recovery","code",codes.get(0)));
        var signed=data(device);
        String id=data(call("GET","/api/account/info",signed.path("token").asString(),null)).path("accountId").asString();
        String pending=challenge("login-lifecycle");
        data(call("PUT","/api/account/"+id+"/status",owner,Map.of("enabled",false)));
        assertThat(callAt(peerPort,"GET","/api/account/info",signed.path("token").asString(),null,null).statusCode()).isEqualTo(401);
        assertThat(callAt(peerPort,"POST","/api/auth/refresh",null,null,cookie(device)).statusCode()).isEqualTo(401);
        data(call("PUT","/api/account/"+id+"/status",owner,Map.of("enabled",true)));
        assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",pending,"factor","recovery","code",codes.get(1))).statusCode()).isEqualTo(400);
        assertThat(callAt(peerPort,"GET","/api/account/info",signed.path("token").asString(),null,null).statusCode()).isEqualTo(401);
        var fresh=data(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",challenge("login-lifecycle"),"factor","recovery","code",codes.get(1))));
        assertThat(fresh.path("token").asString()).isNotBlank();
    }

    @Test void abnormalAllowsMfaButBatchDisableAndDeletionRejectPendingProofsAndOldDevices() throws Exception {
        var firstCodes=bind("mfa-lifecycle-batch-a");
        var secondCodes=bind("mfa-lifecycle-batch-b");
        var first=recoverySession("mfa-lifecycle-batch-a","verbatim password ",firstCodes.get(0));
        var second=recoverySession("mfa-lifecycle-batch-b","verbatim password ",secondCodes.get(0));
        String firstId=data(call("GET","/api/account/info",data(first).path("token").asString(),null)).path("accountId").asString();
        String secondId=data(call("GET","/api/account/info",data(second).path("token").asString(),null)).path("accountId").asString();
        String pending=challenge("mfa-lifecycle-batch-a");
        data(call("PUT","/api/account/"+firstId+"/status",owner,Map.of("status","3")));
        var abnormal=call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",pending,"factor","recovery","code",firstCodes.get(1)));
        data(abnormal);
        assertThat(call("GET","/api/account/info",data(first).path("token").asString(),null).statusCode()).isEqualTo(200);
        String abnormalFreshProof=challenge("mfa-lifecycle-batch-a");
        var abnormalFresh=call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",abnormalFreshProof,"factor","recovery","code",firstCodes.get(2)));
        data(abnormalFresh);
        String ownerId=data(call("GET","/api/account/info",owner,null)).path("accountId").asString();
        assertThat(call("PUT","/api/account/disable-batch?ids="+firstId+"&ids="+ownerId,owner,Map.of())
                .statusCode()).isEqualTo(403);
        assertThat(call("GET","/api/account/info",data(abnormal).path("token").asString(),null).statusCode()).isEqualTo(200);
        List<String> pendingProofs=List.of(challenge("mfa-lifecycle-batch-a"),challenge("mfa-lifecycle-batch-b"));
        String targets="ids="+firstId+"&ids="+secondId;
        data(call("PUT","/api/account/disable-batch?"+targets,owner,Map.of()));
        for (var device:List.of(first,second,abnormal,abnormalFresh)) assertSessionRevoked(device);
        for (String proof:pendingProofs)
            assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",proof,"factor","totp","code","755224")).statusCode()).isEqualTo(400);
        data(call("PUT","/api/account/"+firstId+"/status",owner,Map.of("status","1")));
        assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",pendingProofs.getFirst(),"factor","totp","code","755224")).statusCode()).isEqualTo(400);
        var reenabled=call("POST","/api/auth/mfa/challenge/verify",null,
                Map.of("challenge",challenge("mfa-lifecycle-batch-a"),"factor","recovery","code",firstCodes.get(3)));
        var reenabledData=data(reenabled);
        assertThat(reenabledData.path("token").asString()).isNotBlank();
        assertThat(data(call("GET","/api/account/security/status",reenabledData.path("token").asString(),null))
                .path("mfa").path("totp").asBoolean()).isTrue();
        for (var device:List.of(first,abnormal,abnormalFresh)) assertSessionRevoked(device);
        data(call("PUT","/api/account/"+firstId+"/status",owner,Map.of("status","2")));
        assertSessionRevoked(reenabled);
        var preview=data(call("GET","/api/account/deletion-preview?"+targets,owner,null));
        assertThat(preview.path("accounts").size()).isEqualTo(2);
        data(call("DELETE","/api/account/delete-batch?"+targets,owner,
                Map.of("confirmationToken",preview.path("confirmationToken").asString())));
        for (String username:List.of("mfa-lifecycle-batch-a","mfa-lifecycle-batch-b"))
            assertThat(call("POST","/api/auth/login",null,
                    Map.of("userName",username,"password","verbatim password ")).statusCode()).isEqualTo(400);
        for (String proof:pendingProofs)
            assertThat(call("POST","/api/auth/mfa/challenge/verify",null,
                    Map.of("challenge",proof,"factor","totp","code","755224")).statusCode()).isEqualTo(400);
        for (var device:List.of(first,second,abnormal,abnormalFresh,reenabled)) assertSessionRevoked(device);
        assertThat(call("GET","/api/account/info",owner,null).statusCode()).isEqualTo(200);
    }

    HttpResponse<String> verifyFrom(Object body,String ip) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/auth/mfa/challenge/verify"))
                .header("Content-Type","application/json").header("X-Freesia-CSRF","1").header("X-Forwarded-For",ip)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }

    String cookie(HttpResponse<String> response) {
        return java.net.HttpCookie.parse(response.headers().firstValue("Set-Cookie").orElseThrow()).getFirst().getValue();
    }
    String challenge(String username) throws Exception {
        return data(call("POST","/api/auth/login",null,Map.of("userName",username,"password","verbatim password ")))
                .path("mfaChallenge").asString();
    }
    List<String> bind(String username,String... roles) throws Exception {
        data(call("POST","/api/account",owner,Map.of("username",username,"password","verbatim password ","roleIds",List.of(roles))));
        String token=login(username,"verbatim password ");
        var proof=data(call("POST","/api/account/security/mfa/totp/provision",token,
                Map.of("currentPassword","verbatim password ","mode","enable")));
        var bound=data(call("PUT","/api/account/security/mfa/totp/enable",token,
                Map.of("proofTicket",proof.path("proofTicket").asString(),"code","287082")));
        var codes=new java.util.ArrayList<String>();
        bound.path("recoveryCodes").forEach(node->codes.add(node.asString()));
        return codes;
    }

    String login(String username, String password) throws Exception {
        return data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", password))).path("token").asString();
    }
    JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }
    HttpResponse<String> call(String method, String path, String access, Object body) throws Exception {
        return callAt(port,method,path,access,body,null);
    }
    HttpResponse<String> callAt(int serverPort,String method,String path,String access,Object body,String refresh) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + serverPort + path)).timeout(Duration.ofSeconds(30))
                .header("Accept-Language", "en").header("X-Freesia-CSRF", "1")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (access != null) request.header("Authorization", access);
        if (refresh != null) request.header("Cookie","freesia_refresh="+refresh);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
