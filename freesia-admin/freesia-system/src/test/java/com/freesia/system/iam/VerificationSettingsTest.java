package com.freesia.system.iam;

import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.freesia.system.RoleHttpFixture.configuredRole;
import static org.assertj.core.api.Assertions.assertThat;

/** S1: policy changes are observed through real login requests, never a private counter API. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"freesia.web.trusted-proxies[0]=127.0.0.1/32", "freesia.web.trusted-proxies[1]=::1/128"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
class VerificationSettingsTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void infrastructure(DynamicPropertyRegistry properties) {
        ENV.register(properties);
    }
    @LocalServerPort int port;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String owner;

    @BeforeAll void bootstrap() throws Exception {
        var secret = temporary.resolve("secret");
        Files.writeString(secret, "Verification45-owner!");
        var log = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=verification-owner",
                "--password-file=" + secret, "--spring.datasource.url=" + ENV.url(),
                "--spring.datasource.username=" + ENV.username(), "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=" + ENV.redisHost(), "--spring.data.redis.port=" + ENV.redisPort(),
                "--spring.data.redis.database=" + ENV.redisDatabase());
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        assertThat(process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(log)).isZero();
        owner = json.readTree(login("Verification45-owner!", "192.0.2.10").body()).path("data").path("token").asString();
    }

    @Test void changingTheThresholdImmediatelyReevaluatesExistingFailuresWithoutClearingThem() throws Exception {
        try {
            policy(5, 900, 900);
            for (int i = 0; i < 3; i++) assertThat(login("wrong", "192.0.2.11").statusCode()).isEqualTo(400);
            policy(3, 900, 900);
            assertThat(login("Verification45-owner!", "192.0.2.11").statusCode()).isEqualTo(429);
            policy(5, 900, 900);
            // The three old failures remain. Two more reach the restored threshold.
            for (int i = 0; i < 2; i++) assertThat(login("wrong", "192.0.2.11").statusCode()).isEqualTo(400);
            assertThat(login("Verification45-owner!", "192.0.2.11").statusCode()).isEqualTo(429);
            assertThat(login("Verification45-owner!", "192.0.2.12").statusCode()).isEqualTo(200);
            assertThat(call("GET", "/api/account/info", owner, null, null).statusCode()).isEqualTo(200);
        } finally { policy(5, 900, 900); }
    }

    @Test void reducingAPauseAppliesToAnAlreadyPausedPairAndDoesNotRestartItsTimer() throws Exception {
        try {
            policy(1, 900, 900);
            assertThat(login("wrong", "192.0.2.13").statusCode()).isEqualTo(400);
            assertThat(login("Verification45-owner!", "192.0.2.13").statusCode()).isEqualTo(429);
            Thread.sleep(1100);
            policy(1, 900, 1);
            assertThat(login("Verification45-owner!", "192.0.2.13").statusCode()).isEqualTo(200);
        } finally { policy(5, 900, 900); }
    }

    @Test void ordinaryUsersCannotReadOrWriteGlobalRulesAndInvalidChangesDoNotModifyThem() throws Exception {
        var created = call("POST", "/api/account", owner,
                json.writeValueAsString(Map.of("username", "verification-ordinary", "password", "ordinary-password",
                        "roleIds", List.of(), "roleCodes", List.of())), null);
        assertThat(created.statusCode()).isEqualTo(200);
        var signed = call("POST", "/api/auth/login", null,
                "{\"userName\":\"verification-ordinary\",\"password\":\"ordinary-password\"}", null);
        String token = json.readTree(signed.body()).path("data").path("token").asString();
        assertThat(call("GET", "/api/settings/verification-settings", token, null, null).statusCode()).isEqualTo(403);
        assertThat(call("PUT", "/api/settings/verification-settings/password", token,
                "{\"maxAttempts\":1,\"windowSeconds\":60,\"recoverySeconds\":60}", null).statusCode()).isEqualTo(403);
        var before = call("GET", "/api/settings/verification-settings", owner, null, null);
        assertThat(before.statusCode()).isEqualTo(200);
        assertThat(call("PUT", "/api/settings/verification-settings/password", owner,
                "{\"maxAttempts\":0,\"windowSeconds\":60,\"recoverySeconds\":60}", null).statusCode()).isEqualTo(400);
        assertThat(call("PUT", "/api/settings/verification-settings/password", owner,
                "{\"maxAttempts\":5,\"windowSeconds\":60,\"recoverySeconds\":60,\"enabled\":false}", null).statusCode()).isEqualTo(400);
        assertThat(call("GET", "/api/settings/verification-settings", owner, null, null).body()).isEqualTo(before.body());
    }

    @Test void optionalIpRequestLimitCombinesAccountsAndRemovingItAppliesImmediately() throws Exception {
        String path="/api/settings/verification-ip";
        try {
            assertThat(call("PUT",path,owner,"{\"maxRequests\":2,\"windowSeconds\":60}",null).statusCode()).isEqualTo(200);
            assertThat(login("wrong","192.0.2.14").statusCode()).isEqualTo(400);
            assertThat(call("POST","/api/auth/login",null,
                    "{\"userName\":\"different-unknown\",\"password\":\"wrong\"}","192.0.2.14").statusCode()).isEqualTo(400);
            assertThat(login("Verification45-owner!","192.0.2.14").statusCode()).isEqualTo(429);
            assertThat(call("PUT",path,owner,"{\"maxRequests\":null,\"windowSeconds\":60}",null).statusCode()).isEqualTo(200);
            assertThat(login("Verification45-owner!","192.0.2.14").statusCode()).isEqualTo(200);
        } finally {
            assertThat(call("PUT",path,owner,"{\"maxRequests\":null,\"windowSeconds\":60}",null).statusCode()).isEqualTo(200);
        }
    }

    @Test void aNewRuleDoesNotResurrectFactsThatExpiredBeforeTheChange() throws Exception {
        try {
            policy(1, 900, 1);
            assertThat(login("wrong", "192.0.2.21").statusCode()).isEqualTo(400);
            Thread.sleep(1100);
            policy(1, 900, 900);
            assertThat(login("Verification45-owner!", "192.0.2.21").statusCode()).isEqualTo(200);

            policy(5, 1, 900);
            assertThat(login("wrong", "192.0.2.22").statusCode()).isEqualTo(400);
            Thread.sleep(1100);
            policy(1, 900, 900);
            assertThat(login("Verification45-owner!", "192.0.2.22").statusCode()).isEqualTo(200);
        } finally { policy(5, 900, 900); }
    }

    @Test void aPauseExtendedBeforeExpiryStillAppliesWhenTheNextRequestArrivesLater() throws Exception {
        try {
            policy(1, 900, 1);
            assertThat(login("wrong", "192.0.2.23").statusCode()).isEqualTo(400);
            policy(1, 900, 900);
            Thread.sleep(1100);
            assertThat(login("Verification45-owner!", "192.0.2.23").statusCode()).isEqualTo(429);
        } finally { policy(5, 900, 900); }
    }

    @Test void extendingALiveWindowOnOneInstanceRetainsAnotherInstancesFailuresAtTheNewThreshold() throws Exception {
        JsonNode previous = passwordPolicy(owner);
        Path peerLog = temporary.resolve("verification-peer.log");
        var peer = new ProcessBuilder(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "--server.port=0", "--spring.profiles.active=test",
                "--spring.datasource.url=" + ENV.url(), "--spring.datasource.username=" + ENV.username(),
                "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=" + ENV.redisHost(), "--spring.data.redis.port=" + ENV.redisPort(),
                "--spring.data.redis.database=" + ENV.redisDatabase(),
                "--spring.data.redis.password=", "--freesia.web.trusted-proxies[0]=127.0.0.1/32",
                "--freesia.web.trusted-proxies[1]=::1/128"))
                .redirectErrorStream(true).redirectOutput(peerLog.toFile()).start();
        try {
            int peerPort = 0;
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            var started = java.util.regex.Pattern.compile("Tomcat started on port ([0-9]+)");
            while (peerPort == 0 && peer.isAlive() && System.nanoTime() < deadline) {
                var found = started.matcher(Files.readString(peerLog));
                if (found.find()) peerPort = Integer.parseInt(found.group(1));
                else Thread.sleep(100);
            }
            assertThat(peerPort).as(Files.readString(peerLog)).isPositive().isNotEqualTo(port);
            // A's existing session must work on B against the same PostgreSQL and Valkey.
            data(callAt(peerPort, "GET", "/api/account/info", owner, null, null));

            int originalWindowSeconds = 5;
            policy(5, originalWindowSeconds, 900);
            long firstFailureStarted = System.nanoTime();
            var first = loginAt(peerPort, "wrong", "192.0.2.24");
            assertThat(first.statusCode()).as(first.body()).isEqualTo(400);
            assertThat(json.readTree(first.body()).path("code").asInt()).isEqualTo(10001);
            policy(2, 900, 900);
            assertThat(System.nanoTime() - firstFailureStarted)
                    .as("A extends the rule while B's first failure is still inside the original window")
                    .isLessThan(Duration.ofSeconds(originalWindowSeconds).toNanos());
            // Leave B idle past the former expiry so the new rule must retain the pre-change failure.
            Thread.sleep(Duration.ofSeconds(originalWindowSeconds).plusMillis(100));
            var second = loginAt(peerPort, "wrong", "192.0.2.24");
            assertThat(second.statusCode()).as(second.body()).isEqualTo(400);
            assertThat(json.readTree(second.body()).path("code").asInt()).isEqualTo(10001);
            // Two failures reach the new threshold; clearing the first or keeping either old setting would allow login.
            for (int targetPort : List.of(peerPort, port)) {
                var paused = loginAt(targetPort, "Verification45-owner!", "192.0.2.24");
                assertThat(paused.statusCode()).as(paused.body()).isEqualTo(429);
                JsonNode rejected = json.readTree(paused.body());
                assertThat(rejected.path("code").asInt()).isEqualTo(10004);
                assertThat(rejected.path("data").isNull()).isTrue();
                assertThat(paused.headers().allValues("Set-Cookie")).isEmpty();
            }
            assertThat(data(loginAt(peerPort, "Verification45-owner!", "192.0.2.25")).path("token").asString()).isNotBlank();
            data(callAt(peerPort, "GET", "/api/account/info", owner, null, null));
        } finally {
            try {
                policy(previous.path("maxAttempts").asInt(), previous.path("windowSeconds").asInt(),
                        previous.path("recoverySeconds").asInt());
            } finally {
                peer.destroy();
                if (!peer.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
                    peer.destroyForcibly();
                    assertThat(peer.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                }
            }
        }
    }

    @Test void loginSwitchesProtectNewSessionsWithoutLockingOutTheOwner() throws Exception {
        var actor = accountAccess("login-switch-user", null, List.of());
        String root = "/api/settings/access-control/";
        var off = json.writeValueAsString(Map.of("enabled", false));
        var on = json.writeValueAsString(Map.of("enabled", true));
        var credentials = json.writeValueAsString(Map.of("userName", "login-switch-user", "password", "Verification-scope-password!"));
        try {
            for (String method : List.of("password-login", "email-login")) {
                assertThat(call("PUT", root + method, actor, off, null).statusCode()).isEqualTo(403);
                data(call("PUT", root + method, owner, off, null));
            }
            assertThat(data(call("GET", "/api/auth/access-config", null, null, null)).path("loginMethods").isEmpty()).isTrue();
            assertThat(call("POST", "/api/auth/login", null, credentials, null).statusCode()).isEqualTo(403);
            assertThat(call("POST", "/api/auth/login-code/send", null,
                    json.writeValueAsString(Map.of("email", "sample@example.test")), null).statusCode()).isEqualTo(403);
            data(call("GET", "/api/account/info", actor, null, null));
            data(login("Verification45-owner!", "192.0.2.184"));
        } finally {
            for (String method : List.of("password-login", "email-login")) data(call("PUT", root + method, owner, on, null));
        }
        data(call("POST", "/api/auth/login", null, credentials, null));
    }

    @Test void publishedBrandIsPublicButOnlyEditorsCanReplaceValidatedImagesAndNames() throws Exception {
        String path = "/api/settings/brand";
        String reader = accountAccess("brand-reader", null,
                List.of(role("BRAND_READ", "SELF", List.of(permission("settings:brand:query")))));
        String writer = accountAccess("brand-editor", null,
                List.of(role("BRAND_EDIT", "SELF", List.of(permission("settings:brand:update")))));
        assertThat(call("GET", path, null, null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", path, writer, null, null).statusCode()).isEqualTo(403);
        int revision = data(call("GET", path, reader, null, null)).path("revision").asInt();
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, 2), "PNG", bytes);
        String png = java.util.Base64.getEncoder().encodeToString(bytes.toByteArray());
        var fields = Map.of("product", "花", "productEn", "Flower", "copyright", "Garden",
                "docs", "https://example.org/docs", "headline", "Flower Admin", "subtitleZh", "轻盈",
                "subtitleEn", "Lightweight", "tagline", "Simple · Refined", "showSubtitle", "false", "showTagline", "true");
        String input = json.writeValueAsString(Map.of("revision", revision, "fields", fields, "images", Map.of("logo", png)));
        assertThat(call("PUT", path, reader, input, null).statusCode()).isEqualTo(403);
        for (String bad : List.of(input.replace("logo", "illustration"), input.replace("logo", "darkIllustration"),
                input.replace("productEn", "showIllustration").replace("Flower", "true"),
                input.replace("tagline", "taglineEn"), input.replace("headline", "headlineZh"),
                input.replace("Simple · Refined", "中文"), input.replace("Simple · Refined", "A".repeat(121)),
                input.replace("false", "invalid"), input.replace("showTagline", "showLogo"),
                input.replace(png, "YmFk"), input.replace("https://example.org/docs", "javascript:alert(1)"),
                input.replace("productEn", "copyrightEn"), input.replace("productEn", "unknown"), input.replace("Flower", "Issuer:Other"))) {
            assertThat(call("PUT", path, writer, bad, null).statusCode()).isEqualTo(400);
        }
        var saved = data(call("PUT", path, writer, input, null));
        assertThat(data(call("GET", "/api/brand", null, null, null))).isEqualTo(saved);
        assertThat(saved.path("values").path("productEn").asString()).isEqualTo("Flower");
        assertThat(saved.path("values").path("copyright").asString()).isEqualTo("Garden");
        assertThat(saved.path("values").path("tagline").asString()).isEqualTo("SIMPLE · REFINED");
        assertThat(saved.path("values").path("showSubtitle").asString()).isEqualTo("false");
        assertThat(saved.path("values").path("subtitleZh").asString()).isEqualTo("轻盈");
        assertThat(saved.path("values").path("subtitleEn").asString()).isEqualTo("Lightweight");
        assertThat(data(call("GET", "/api/mail-template/builtin?sendType=LOGIN_CODE&language=en", owner, null, null))
                .path("subject").asString()).startsWith("Flower — ");
        var preview = Map.of("sendType", "LOGIN_CODE", "language", "en", "subject", "{{appName}}",
                "content", "<p>{{code}} {{validityMinutes}}</p>");
        assertThat(data(call("POST", "/api/mail-template/preview", owner, json.writeValueAsString(preview), null))
                .path("subject").asString()).isEqualTo("Flower");
        assertThat(call("PUT", path, writer, input, null).statusCode()).isEqualTo(409);
        var url = "/api/brand/images/" + saved.path("values").path("logo").asString();
        var image = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + url)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(image.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(image.body()).isEqualTo(bytes.toByteArray());
        var reset = new java.util.HashMap<String, String>();
        fields.keySet().forEach(key -> reset.put(key, ""));
        var clear = Map.of("revision", revision + 1, "fields", reset,
                "images", Map.of("logo", ""));
        data(call("PUT", path, writer, json.writeValueAsString(clear), null));
        assertThat(call("GET", url, null, null, null).statusCode()).isEqualTo(404);
    }

    @Test void recoveryReadAndUpdateAreIndependentOfDataScope() throws Exception {
        String path = "/api/settings/access-control", update = path + "/forgot-password";
        String read = permission("settings:access-control:query");
        String write = permission("settings:access-control:forgot-password");
        String reader = accountAccess("recovery-reader", null, List.of(role("RECOVERY_READ", "SELF", List.of(read))));
        String writer = accountAccess("recovery-writer", null, List.of(role("RECOVERY_WRITE", "SELF", List.of(write))));
        String withoutPermission = accountAccess("recovery-empty", null, List.of(
                role("RECOVERY_EMPTY", "ALL", List.of())));
        assertThat(call("GET", path, withoutPermission, null, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", path, writer, null, null).statusCode()).isEqualTo(403);
        for (String denied : List.of(reader, withoutPermission))
            assertThat(call("PUT", update, denied, "{\"enabled\":false}", null).statusCode()).isEqualTo(403);
        assertThat(data(call("GET", path, reader, null, null)).path("forgotPasswordEnabled").asBoolean()).isTrue();
        try {
            data(call("PUT", update, writer, "{\"enabled\":false}", null));
            assertThat(data(call("GET", path, reader, null, null)).path("forgotPasswordEnabled").asBoolean()).isFalse();
        } finally { data(call("PUT", update, owner, "{\"enabled\":true}", null)); }
    }

    @Test void ordinaryAllDataReadersAndWritersHaveIndependentVerificationPermissions() throws Exception {
        String query = permission("system:verification:query");
        String update = permission("system:verification:update");
        String readerRole = role("VERIFICATION_READ_ALL", "ALL", List.of(query));
        String writerRole = role("VERIFICATION_WRITE_ALL", "ALL", List.of(update));
        String reader = accountAccess("verification-reader", null, List.of(readerRole));
        String writer = accountAccess("verification-writer", null, List.of(writerRole));
        JsonNode previous = passwordPolicy(owner);
        JsonNode previousIp = data(call("GET", "/api/settings/verification-ip", owner, null, null));
        try {
            assertReads(reader, 200);
            JsonNode beforeDenied = data(call("GET", "/api/settings/verification-settings", owner, null, null));
            assertWritesDenied(reader);
            assertThat(data(call("GET", "/api/settings/verification-settings", owner, null, null)))
                    .isEqualTo(beforeDenied);
            assertThat(data(call("GET", "/api/settings/verification-ip", owner, null, null))).isEqualTo(previousIp);

            assertReads(writer, 403);
            assertThat(data(call("PUT", "/api/settings/verification-settings/password", writer,
                    "{\"maxAttempts\":4,\"windowSeconds\":75,\"recoverySeconds\":90}", null)).asBoolean()).isTrue();
            JsonNode visible = passwordPolicy(reader);
            assertThat(visible.path("maxAttempts").asInt()).isEqualTo(4);
            assertThat(visible.path("windowSeconds").asInt()).isEqualTo(75);
            assertThat(visible.path("recoverySeconds").asInt()).isEqualTo(90);
            assertThat(data(call("PUT", "/api/settings/verification-ip", writer,
                    "{\"maxRequests\":null,\"windowSeconds\":120}", null)).asBoolean()).isTrue();
            JsonNode visibleIp = data(call("GET", "/api/settings/verification-ip", reader, null, null));
            assertThat(visibleIp.path("maxRequests").isNull()).isTrue();
            assertThat(visibleIp.path("windowSeconds").asInt()).isEqualTo(120);
            assertReads(writer, 403);
        } finally {
            restorePolicies(previous, previousIp);
        }
    }

    @Test void verificationSettingsAreGlobalAcrossDataScopes() throws Exception {
        String query = permission("system:verification:query");
        String update = permission("system:verification:update");
        String otherAll = role("VERIFICATION_OTHER_ALL", "ALL",
                List.of(permission("system:account:query")));
        String organization = organization("verification-scope");
        JsonNode before = data(call("GET", "/api/settings/verification-settings", owner, null, null));
        JsonNode beforeIp = data(call("GET", "/api/settings/verification-ip", owner, null, null));
        for (String scope : List.of("SELF", "ORG")) {
            String limited = role("VERIFICATION_" + scope, scope, List.of(query, update));
            String actor = accountAccess("verification-" + scope.toLowerCase(java.util.Locale.ROOT),
                    organization, List.of(limited, otherAll));
            JsonNode info = data(call("GET", "/api/account/info", actor, null, null));
            assertThat(info.path("buttons").toString()).contains("system:verification:query", "system:verification:update");
            data(call("GET", "/api/account/list", actor, null, null));
            assertReads(actor, 200);
        }
        assertThat(data(call("GET", "/api/settings/verification-settings", owner, null, null))).isEqualTo(before);
        assertThat(data(call("GET", "/api/settings/verification-ip", owner, null, null))).isEqualTo(beforeIp);
    }

    @Test void mixedScopesDoNotRestrictVerificationActions() throws Exception {
        String query = permission("system:verification:query");
        String update = permission("system:verification:update");
        String queryAll = role("VERIFICATION_MIXED_READ_ALL", "ALL", List.of(query));
        String querySelf = role("VERIFICATION_MIXED_READ_SELF", "SELF", List.of(query));
        String updateAll = role("VERIFICATION_MIXED_WRITE_ALL", "ALL", List.of(update));
        String updateSelf = role("VERIFICATION_MIXED_WRITE_SELF", "SELF", List.of(update));
        String reader = accountAccess("verification-mixed-reader", null, List.of(queryAll, updateSelf));
        String writer = accountAccess("verification-mixed-writer", null, List.of(querySelf, updateAll));
        JsonNode previous = passwordPolicy(owner);
        JsonNode previousIp = data(call("GET", "/api/settings/verification-ip", owner, null, null));
        try {
            assertReads(reader, 200);
            assertReads(writer, 200);
            assertThat(data(call("PUT", "/api/settings/verification-settings/password", reader,
                    "{\"maxAttempts\":6,\"windowSeconds\":120,\"recoverySeconds\":180}", null)).asBoolean()).isTrue();
            assertThat(passwordPolicy(reader).path("maxAttempts").asInt()).isEqualTo(6);
            assertThat(data(call("PUT", "/api/settings/verification-ip", writer,
                    "{\"maxRequests\":null,\"windowSeconds\":180}", null)).asBoolean()).isTrue();
            assertThat(data(call("GET", "/api/settings/verification-ip", reader, null, null))
                    .path("windowSeconds").asInt()).isEqualTo(180);
            assertReads(writer, 200);
        } finally {
            restorePolicies(previous, previousIp);
        }
    }

    @Test void emptyRolesDoNotSupplyVerificationPermissions() throws Exception {
        String withoutPermission = role("VERIFICATION_EMPTY", "ALL", List.of());
        String actor = accountAccess("verification-empty", null, List.of(withoutPermission));
        JsonNode before = data(call("GET", "/api/settings/verification-settings", owner, null, null));
        JsonNode beforeIp = data(call("GET", "/api/settings/verification-ip", owner, null, null));
        assertReads(actor, 403);
        assertWritesDenied(actor);
        assertThat(data(call("GET", "/api/settings/verification-settings", owner, null, null))).isEqualTo(before);
        assertThat(data(call("GET", "/api/settings/verification-ip", owner, null, null))).isEqualTo(beforeIp);
    }

    // Public role/catalog/account fixtures follow OrganizationManagementTest and AdminPasswordResetTest.
    String permission(String code) throws Exception {
        for (JsonNode node : data(call("GET", "/api/role/permission-options", owner, null, null))) {
            if (code.equals(node.path("authMark").asString())) return node.path("id").asString();
        }
        throw new AssertionError("Missing permission " + code);
    }

    String role(String code, String scope, List<String> uses) throws Exception {
        return configuredRole((method, path, body) -> data(call(method, path, owner, json.writeValueAsString(body), null)),
                code, code, scope, List.of(), uses);
    }

    String organization(String code) throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null, null)).get(0).path("id").asString();
        return data(call("POST", "/api/organization", owner, json.writeValueAsString(Map.of(
                "parentId", root, "code", code, "name", code, "sort", 0
        )), null)).asString();
    }

    String accountAccess(String username, String organization, List<String> roles) throws Exception {
        var input = new LinkedHashMap<String, Object>(Map.of("username", username,
                "password", "Verification-scope-password!", "roleIds", roles, "roleCodes", List.of()));
        input.put("organizationId", organization);
        data(call("POST", "/api/account", owner, json.writeValueAsString(input), null));
        String token = data(call("POST", "/api/auth/login", null, json.writeValueAsString(Map.of(
                "userName", username, "password", "Verification-scope-password!"
        )), null)).path("token").asString();
        assertThat(data(call("GET", "/api/account/info", token, null, null)).path("roles").toString())
                .doesNotContain("R_SUPER");
        return token;
    }

    void assertReads(String token, int expected) throws Exception {
        for (String path : List.of("/api/settings/verification-settings", "/api/settings/verification-ip")) {
            var response = call("GET", path, token, null, null);
            assertThat(response.statusCode()).as(path + ": " + response.body()).isEqualTo(expected);
            if (expected == 200) data(response);
            else assertThat(json.readTree(response.body()).path("data").isNull()).isTrue();
        }
    }

    void assertWritesDenied(String token) throws Exception {
        for (String scene : List.of("password", "login-mfa")) {
            var response = call("PUT", "/api/settings/verification-settings/" + scene, token,
                    "{\"maxAttempts\":1,\"windowSeconds\":60,\"recoverySeconds\":60}", null);
            assertThat(response.statusCode()).as(scene + ": " + response.body()).isEqualTo(403);
        }
        var ip = call("PUT", "/api/settings/verification-ip", token,
                "{\"maxRequests\":1,\"windowSeconds\":30}", null);
        assertThat(ip.statusCode()).as(ip.body()).isEqualTo(403);
    }

    JsonNode passwordPolicy(String token) throws Exception {
        for (JsonNode policy : data(call("GET", "/api/settings/verification-settings", token, null, null))) {
            if ("password".equals(policy.path("sceneKey").asString())) return policy;
        }
        throw new AssertionError("Password verification policy is missing");
    }

    void restorePolicies(JsonNode password, JsonNode ip) throws Exception {
        var input = new LinkedHashMap<String, Object>();
        input.put("maxRequests", ip.path("maxRequests").isNull() ? null : ip.path("maxRequests").asInt());
        input.put("windowSeconds", ip.path("windowSeconds").asInt());
        data(call("PUT", "/api/settings/verification-ip", owner, json.writeValueAsString(input), null));
        policy(password.path("maxAttempts").asInt(), password.path("windowSeconds").asInt(),
                password.path("recoverySeconds").asInt());
    }

    JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode envelope = json.readTree(response.body());
        assertThat(envelope.path("code").asInt()).isEqualTo(200);
        return envelope.path("data");
    }

    void policy(int failures, int window, int pause) throws Exception {
        var response = call("PUT", "/api/settings/verification-settings/password", owner,
                json.writeValueAsString(Map.of("maxAttempts", failures, "windowSeconds", window, "recoverySeconds", pause)), null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }
    HttpResponse<String> login(String password, String ip) throws Exception {
        return loginAt(port, password, ip);
    }
    HttpResponse<String> loginAt(int targetPort, String password, String ip) throws Exception {
        return callAt(targetPort, "POST", "/api/auth/login", null,
                json.writeValueAsString(Map.of("userName", "verification-owner", "password", password)), ip);
    }
    HttpResponse<String> call(String method, String path, String token, String body, String ip) throws Exception {
        return callAt(port, method, path, token, body, ip);
    }
    HttpResponse<String> callAt(int targetPort, String method, String path, String token, String body, String ip) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + targetPort + path))
                .timeout(Duration.ofSeconds(20)).header("X-Freesia-CSRF", "1").header("Accept-Language", "en")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", token);
        if (body != null) request.header("Content-Type", "application/json");
        if (ip != null) request.header("X-Forwarded-For", ip);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
