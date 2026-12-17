package com.freesia.admin;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles(value = "prod", inheritProfiles = false)
class ProductionDocumentationTest extends IntegrationTest {
    @LocalServerPort int port;

    @Test
    void productionDoesNotPublishDocumentationOrUiAssets() throws Exception {
        var client = HttpClient.newHttpClient();
        for (var path : List.of("/swagger-ui.html", "/swagger-ui/index.html", "/swagger-ui/swagger-initializer.js",
                "/v3/api-docs", "/v3/api-docs?lang=en", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
                "/webjars/swagger-ui/index.html")) {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(404);
            assertThat(response.body()).contains("\"code\":404", "内容不存在");
            assertThat(response.headers().firstValue("X-Trace-Id")).isPresent();
        }
    }
}
