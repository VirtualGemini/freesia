package com.freesia.system.iam;

import com.freesia.system.SystemTestApplication;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** S1: personal profile persistence and identity isolation through public HTTP only. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PersonalProfileTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("personal_profile").withUsername("freesia").withPassword("test-only");
    static final GenericContainer<?> VALKEY = new GenericContainer<>("valkey/valkey:8.1.6-alpine")
            .withExposedPorts(6379);

    static {
        POSTGRES.start();
        VALKEY.start();
    }

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", VALKEY::getHost);
        registry.add("spring.data.redis.port", () -> VALKEY.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }

    @LocalServerPort int port;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String owner;

    @BeforeAll
    void initializeThroughThePublicBootstrapCommand() throws Exception {
        Path secret = temporary.resolve("bootstrap-secret");
        Files.writeString(secret, "Profile-owner-password!");
        Path output = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=profile-owner",
                "--password-file=" + secret, "--spring.profiles.active=test",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + VALKEY.getHost(),
                "--spring.data.redis.port=" + VALKEY.getMappedPort(6379),
                "--spring.data.redis.password=");
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        owner = login("profile-owner", "Profile-owner-password!");
    }

    @Test
    void anAccountWithoutManagementRightsSavesItsOwnProfileAndCannotOverwriteAnotherAccount() throws Exception {
        String firstId = createAccount("profile-first");
        String secondId = createAccount("profile-second");
        String first = login("profile-first", "Profile-test-password!");
        String second = login("profile-second", "Profile-test-password!");
        JsonNode runtime = data(call("GET", "/api/account/info", first, null));
        assertThat(runtime.path("roles").isEmpty()).isTrue();
        assertThat(runtime.path("buttons").isEmpty()).isTrue();

        assertThat(data(call("PUT", "/api/account/profile", second, """
                {"nickname":"另一位用户","email":"second@example.test"}
                """)).asBoolean()).isTrue();
        assertThat(data(call("PUT", "/api/account/profile", first, """
                {
                  "realName":"林晓",
                  "nickname":"小林",
                  "email":"profile-contact@example.test",
                  "phone":"13800138000",
                  "gender":3,
                  "address":"上海",
                  "introduction":"维护文档与产品资料。",
                  "signature":"保持清晰",
                  "position":"工程师",
                  "company":"Freesia",
                  "tags":["工程","文档"]
                }
                """)).asBoolean()).isTrue();

        // A separate login must read the persisted profile, without relying on a page snapshot.
        String anotherDevice = login("profile-first", "Profile-test-password!");
        JsonNode detail = data(call("GET", "/api/account/detail", anotherDevice, null));
        assertThat(detail.path("accountId").asString()).isEqualTo(firstId);
        assertThat(detail.path("userName").asString()).isEqualTo("profile-first");
        assertThat(detail.path("realName").asString()).isEqualTo("林晓");
        assertThat(detail.path("nickname").asString()).isEqualTo("小林");
        assertThat(detail.path("email").asString()).isEqualTo("profile-contact@example.test");
        assertThat(detail.path("phone").asString()).isEqualTo("13800138000");
        assertThat(detail.path("gender").asInt()).isEqualTo(3);
        assertThat(detail.path("address").asString()).isEqualTo("上海");
        assertThat(detail.path("introduction").asString()).isEqualTo("维护文档与产品资料。");
        assertThat(detail.path("signature").asString()).isEqualTo("保持清晰");
        assertThat(detail.path("position").asString()).isEqualTo("工程师");
        assertThat(detail.path("company").asString()).isEqualTo("Freesia");
        assertThat(detail.path("tags")).isEqualTo(json.readTree("[\"工程\",\"文档\"]"));
        assertThat(detail.path("roles")).isEqualTo(runtime.path("roles"));
        assertThat(detail.path("buttons")).isEqualTo(runtime.path("buttons"));
        assertThat(detail.path("language")).isEqualTo(runtime.path("language"));

        var forgedTarget = call("PUT", "/api/account/profile", first,
                json.writeValueAsString(Map.of("accountId", secondId, "nickname", "越权覆盖")));
        assertThat(forgedTarget.statusCode()).as(forgedTarget.body()).isEqualTo(400);
        var anonymous = call("PUT", "/api/account/profile", null, "{\"nickname\":\"匿名覆盖\"}");
        assertThat(anonymous.statusCode()).as(anonymous.body()).isEqualTo(401);

        JsonNode unaffected = data(call("GET", "/api/account/detail", second, null));
        assertThat(unaffected.path("accountId").asString()).isEqualTo(secondId);
        assertThat(unaffected.path("nickname").asString()).isEqualTo("另一位用户");
        assertThat(unaffected.path("email").asString()).isEqualTo("second@example.test");
        assertThat(data(call("GET", "/api/account/detail", first, null)).path("nickname").asString())
                .isEqualTo("小林");
    }

    @Test
    void aDisplayTimeZoneFollowsTheAccountAndCanBeClearedWithoutChangingAnotherAccount() throws Exception {
        createAccount("profile-time-zone");
        createAccount("profile-other-zone");
        String first = login("profile-time-zone", "Profile-test-password!");
        String second = login("profile-other-zone", "Profile-test-password!");
        assertThat(data(call("PUT", "/api/account/time-zone", first,
                "{\"timeZone\":\"America/New_York\"}")).asBoolean()).isTrue();
        String anotherDevice = login("profile-time-zone", "Profile-test-password!");
        assertThat(data(call("GET", "/api/account/detail", anotherDevice, null))
                .path("timeZone").asString()).isEqualTo("America/New_York");
        assertThat(data(call("GET", "/api/account/info", anotherDevice, null))
                .path("timeZone").asString()).isEqualTo("America/New_York");
        assertThat(data(call("GET", "/api/account/detail", second, null)).path("timeZone").isNull()).isTrue();

        for (String invalid : List.of("{}", "{\"timeZone\":\"Not/AZone\"}", "{\"timeZone\":\"+08:00\"}")) {
            var response = call("PUT", "/api/account/time-zone", first, invalid);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        }
        assertThat(data(call("GET", "/api/account/detail", anotherDevice, null))
                .path("timeZone").asString()).isEqualTo("America/New_York");
        assertThat(data(call("PUT", "/api/account/time-zone", first, "{\"timeZone\":null}"))
                .asBoolean()).isTrue();
        JsonNode cleared = data(call("GET", "/api/account/detail", anotherDevice, null));
        assertThat(cleared.has("timeZone")).isTrue();
        assertThat(cleared.path("timeZone").isNull()).isTrue();
    }

    @Test
    void optionalFieldsCanBeClearedWithoutOpeningTheProfileWhitelist() throws Exception {
        createAccount("profile-clear-fields");
        String access = login("profile-clear-fields", "Profile-test-password!");
        assertThat(data(call("PUT", "/api/account/profile", access, """
                {"nickname":"保留昵称","email":"contact@example.test","phone":"13800138000",
                 "gender":3,"company":"Freesia","tags":["工程","文档"]}
                """)).asBoolean()).isTrue();
        assertThat(data(call("PUT", "/api/account/profile", access,
                "{\"phone\":\"   \",\"gender\":null,\"tags\":null}")).asBoolean()).isTrue();
        JsonNode partial = data(call("GET", "/api/account/detail", access, null));
        assertThat(partial.path("nickname").asString()).isEqualTo("保留昵称");
        assertThat(partial.path("email").asString()).isEqualTo("contact@example.test");
        assertThat(partial.path("company").asString()).isEqualTo("Freesia");
        assertThat(partial.path("phone").isNull()).isTrue();
        assertThat(partial.path("gender").isNull()).isTrue();
        assertThat(partial.path("tags")).isEqualTo(json.readTree("[]"));

        for (String field : List.of("username", "securityEmail", "password", "roles", "organizationId",
                "enabled", "language", "timeZone")) {
            var response = call("PUT", "/api/account/profile", access,
                    json.writeValueAsString(Map.of(field, "forbidden", "nickname", "不应保存")));
            assertThat(response.statusCode()).as(field + ": " + response.body()).isEqualTo(400);
        }
        assertThat(data(call("GET", "/api/account/detail", access, null)).path("nickname").asString())
                .isEqualTo("保留昵称");
        assertThat(data(call("PUT", "/api/account/profile", access, """
                {"realName":null,"nickname":"","email":"","phone":"","gender":null,"address":null,
                 "introduction":null,"signature":null,"position":null,"company":null,"tags":[]}
                """)).asBoolean()).isTrue();
        var response = call("GET", "/api/account/detail", access, null);
        JsonNode empty = data(response);
        for (String field : List.of("realName", "nickname", "email", "phone", "gender", "address",
                "introduction", "signature", "position", "company")) {
            assertThat(empty.has(field)).as(field).isTrue();
            assertThat(empty.path(field).isNull()).as(field).isTrue();
        }
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(empty.path("tags")).isEqualTo(json.readTree("[]"));
        assertThat(empty.has("passwordHash")).isFalse();
        assertThat(empty.has("totpCipher")).isFalse();
    }

    @Test
    void editingAnotherFieldPreservesExistingValuesWithinTheWiderAccountStorageLimits() throws Exception {
        String id = createAccount("profile-existing");
        String nickname = "n".repeat(80);
        String email = "person@" + "a".repeat(60) + "." + "b".repeat(60) + ".example";
        assertThat(data(call("PUT", "/api/account/" + id, owner, json.writeValueAsString(Map.of(
                "username", "profile-existing", "nickname", nickname, "email", email, "phone", "office desk"
        )))).asBoolean()).isTrue();
        String access = login("profile-existing", "Profile-test-password!");
        assertThat(data(call("PUT", "/api/account/profile", access, "{\"signature\":\"保存新签名\"}"))
                .asBoolean()).isTrue();
        JsonNode detail = data(call("GET", "/api/account/detail", access, null));
        assertThat(detail.path("nickname").asString()).isEqualTo(nickname);
        assertThat(detail.path("email").asString()).isEqualTo(email);
        assertThat(detail.path("phone").asString()).isEqualTo("office desk");
        assertThat(detail.path("signature").asString()).isEqualTo("保存新签名");
        assertThat(data(call("GET", "/api/account/info", access, null)).path("nickname").asString())
                .isEqualTo(nickname);
    }

    @Test
    void invalidProfileFieldsReturnLocalizedValidationMessages() throws Exception {
        createAccount("profile-validation");
        String access = login("profile-validation", "Profile-test-password!");
        data(call("PUT", "/api/account/profile", access,
                "{\"nickname\":\"Unchanged profile\",\"email\":\"profile-validation@example.test\"}"));
        String invalid = json.writeValueAsString(Map.of("nickname", "n".repeat(51), "email", "not-an-email"));
        var translations = Map.of(
                "zh-CN", List.of("最多允许 50 个字符。", "请输入有效的联系邮箱。"),
                "en-US", List.of("Use at most 50 characters.", "Enter a valid contact email."));

        for (var expected : translations.entrySet()) {
            var response = call("PUT", "/api/account/profile", access, invalid, expected.getKey());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
            JsonNode envelope = json.readTree(response.body());
            assertThat(envelope.path("code").asInt()).isEqualTo(400);
            assertThat(envelope.path("msg").asString())
                    .contains(expected.getValue().toArray(String[]::new))
                    .doesNotContain("{iam.validation.");
            assertThat(envelope.path("data").isNull()).isTrue();
            assertThat(response.headers().firstValue("X-Trace-Id").orElse("")).isNotBlank();
        }

        JsonNode unchanged = data(call("GET", "/api/account/detail", access, null));
        assertThat(unchanged.path("nickname").asString()).isEqualTo("Unchanged profile");
        assertThat(unchanged.path("email").asString()).isEqualTo("profile-validation@example.test");
    }

    private String createAccount(String username) throws Exception {
        return data(call("POST", "/api/account", owner, json.writeValueAsString(Map.of(
                "username", username, "password", "Profile-test-password!", "roleIds", List.of())))).asString();
    }

    private String login(String username, String password) throws Exception {
        return data(call("POST", "/api/auth/login", null,
                json.writeValueAsString(Map.of("userName", username, "password", password))))
                .path("token").asString();
    }

    private JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode envelope = json.readTree(response.body());
        assertThat(envelope.path("code").asInt()).isEqualTo(200);
        return envelope.path("data");
    }

    private HttpResponse<String> call(String method, String path, String access, String body) throws Exception {
        return call(method, path, access, body, "en");
    }

    private HttpResponse<String> call(String method, String path, String access, String body, String language) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .header("Accept-Language", language)
                .header("X-Freesia-CSRF", "1")
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (access != null) request.header("Authorization", access);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
