package com.freesia.system.notification.template;

import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Isolated PostgreSQL/Valkey; bootstrap via the public CLI and access configuration only via HTTP. */
@DirtiesContext
abstract class TemplateHttpFixture {
    abstract TestInfrastructure infrastructure();

    @LocalServerPort int port;
    @TempDir static Path temporary;
    final JsonMapper json = JsonMapper.builder().build();
    final HttpClient http = HttpClient.newHttpClient();
    String token;

    @BeforeAll void bootstrap() throws Exception {
        var env = infrastructure();
        Path secret = temporary.resolve("initial-password");
        String password = UUID.randomUUID().toString();
        Files.writeString(secret, password);
        // Use the real CLI in a separate JVM; a second Spring context in this process would replace Sa-Token's global runtime.
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", classpath,
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=template-owner", "--password-file=" + secret,
                "--spring.profiles.active=test", "--spring.datasource.url=" + env.url(), "--spring.datasource.username=" + env.username(),
                "--spring.datasource.password=" + env.password(), "--spring.data.redis.host=" + env.redisHost(),
                "--spring.data.redis.port=" + env.redisPort(),
                "--spring.data.redis.database=" + env.redisDatabase(), "--spring.data.redis.password=", "--spring.main.banner-mode=off")
                .redirectErrorStream(true).redirectOutput(temporary.resolve("bootstrap.log").toFile()).start();
        assertThat(process.waitFor(40, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        token = data(call("POST", "/api/auth/login", null, Map.of("userName", "template-owner", "password", password))).path("token").asString();
    }

    HttpResponse<String> get(String suffix) throws Exception { return call("GET", "/api/mail-template" + suffix, token, null); }
    HttpResponse<String> command(String method, String suffix, Object payload) throws Exception {
        return call(method, "/api/mail-template" + suffix, token, payload);
    }
    JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }
    HttpResponse<String> call(String method, String path, String access, Object body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20))
                .header("X-Freesia-CSRF", "1").header("Accept-Language", "en");
        if (access != null) req.header("Authorization", access);
        if (body != null) req.header("Content-Type", "application/json");
        return http.send(req.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }
}
