package com.freesia.system.dashboard;

import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** Boots this module alone: it must not need a bean of any other business module. */
@ApplicationModuleTest(classes = SystemTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DirtiesContext
class DashboardModuleTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void infrastructure(DynamicPropertyRegistry registry) { ENV.register(registry); }

    @LocalServerPort int port;

    @Test
    void productInformationIsPublic() throws Exception {
        var response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/product")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(
                "{\"code\":200,\"msg\":\"OK\",\"data\":{\"productName\":\"Freesia\",\"applicationName\":\"Freesia Admin\",\"version\":\"0.1.0\"}}");
    }
}
