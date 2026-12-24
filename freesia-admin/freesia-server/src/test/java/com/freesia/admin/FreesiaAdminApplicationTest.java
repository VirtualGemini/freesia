package com.freesia.admin;

import cn.dev33.satoken.SaManager;
import com.freesia.framework.web.RuntimeLogMessages;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FreesiaAdminApplicationTest extends IntegrationTest {
    @LocalServerPort int port;

    @Autowired RuntimeLogMessages logs;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired StringRedisTemplate valkey;
    @Autowired Flyway flyway;
    @Autowired ObjectProvider<CacheManager> cacheManagers;

    @Test
    void registeredBeanDependenciesAreAcyclic(@Autowired DefaultListableBeanFactory beans) {
        assertThat(beans.isAllowCircularReferences()).isFalse();
        var checked = new HashSet<String>();
        var path = new LinkedHashSet<String>();
        for (String name : beans.getSingletonNames()) checkDependencies(beans, name, path, checked);
        for (String name : beans.getBeanDefinitionNames()) checkDependencies(beans, name, path, checked);
    }

    // Follow only dependencies Spring has registered. Do not resolve lazy providers or create more beans.
    private static void checkDependencies(DefaultListableBeanFactory beans, String name, Set<String> path, Set<String> checked) {
        if (checked.contains(name)) return;
        if (!path.add(name)) throw new AssertionError("Bean dependency cycle: " + String.join(" -> ", path) + " -> " + name);
        for (String dependency : beans.getDependenciesForBean(name)) checkDependencies(beans, dependency, path, checked);
        path.remove(name);
        checked.add(name);
    }

    @Test
    void swaggerSelectsLocalizedLiveOperationsWithoutChangingApplicationLocale() throws Exception {
        assertThat(get("/swagger-ui.html").statusCode()).isBetween(300, 399);
        assertThat(get("/swagger-ui/index.html").body()).contains("swagger-ui-bundle.js");
        var config = document("/v3/api-docs/swagger-config");
        assertThat(config.path("urls.primaryName").asString()).isEqualTo("en");
        assertThat(config.path("urls").toString()).contains("/v3/api-docs?lang=zh", "/v3/api-docs?lang=en");
        for (String language : new String[]{"", "zh", "en", "zh"}) {
            var api = document("/v3/api-docs" + (language.isEmpty() ? "" : "?lang=" + language));
            boolean chinese = language.equals("zh");
            var paths = api.path("paths");
            assertThat(paths.propertyNames()).allMatch(path -> path.startsWith("/api/"));
            var login = paths.path("/api/auth/login").path("post");
            assertThat(login.path("summary").asString()).isEqualTo(chinese ? "密码登录" : "Sign in with a password");
            assertThat(login.path("parameters").toString()).contains("X-Freesia-CSRF");
            assertThat(login.path("responses").propertyNames()).contains("200", "400", "403", "429", "503");
            assertThat(api.at("/servers/0/url").asString()).isEqualTo("/");
            assertThat(paths.path("/api/auth/refresh").path("post").path("security").toString()).contains("RefreshCookie");
            assertThat(paths.path("/api/auth/logout").path("post").path("security").toString())
                    .contains("RefreshCookie", "Authorization").doesNotContain("{}");
            assertThat(paths.path("/api/file/upload").path("post").path("requestBody").toString())
                    .contains("application/octet-stream", "binary");
            assertThat(paths.path("/api/file/download").path("get").path("responses").path("200").toString())
                    .contains("application/octet-stream");
            assertThat(api.at("/components/schemas/LoginRequest/properties/userName/description").asString())
                    .contains(chinese ? "安全邮箱" : "security email");
            var accounts = paths.path("/api/account/list").path("get");
            assertThat(accounts.path("security").toString()).contains("Authorization");
            assertThat(accounts.path("responses").propertyNames()).contains("401", "403");
            assertThat(accounts.path("description").asString()).contains("system:account:query");
            assertThat(paths.path("/api/product").path("get").has("security")).isFalse();
            assertThat(api.at("/components/schemas/ApiError/properties").propertyNames()).containsExactlyInAnyOrder("code", "msg", "data");
            for (var path : paths) {
                for (var operation : path) {
                    assertThat(operation.path("responses").has("200")).isTrue();
                    assertThat(operation.path("summary").asString()).matches(chinese ? ".*\\p{IsHan}.*" : "[A-Za-z].*");
                    assertThat(operation.at("/tags/0").asString()).matches(chinese ? ".*\\p{IsHan}.*" : "[A-Za-z].*");
                }
            }
            assertThat(api.toString()).doesNotContain(".message.openapi.");
        }
        assertThat(get("/api/nowhere?lang=zh").body()).contains("This content could not be found");
    }

    @Test
    void documentExcludesLogDeletionAndDistinguishesLoginOutcomesAndFileErrors() throws Exception {
        var api = document("/v3/api-docs");
        var paths = api.path("paths");
        assertThat(paths.has("/api/log/{kind}/clean")).isFalse();
        assertThat(paths.has("/api/log/{kind}/delete-batch")).isFalse();
        assertThat(paths.path("/api/log/archives").path("get").path("parameters").toString()).contains("kind", "createdStart");
        assertThat(api.at("/components/schemas/ArchiveDetail/properties").propertyNames()).contains("job", "volumes");
        assertThat(api.at("/components/schemas/ArchivePreview/properties").propertyNames()).contains("destination", "count", "busy");
        assertThat(api.at("/components/schemas/ArchivePage/properties").propertyNames()).contains("records", "current");
        assertThat(paths.path("/api/log/archives/{id}/download").path("get").at("/responses/200/content").has("application/zip")).isTrue();
        var data = api.at("/components/schemas/PasswordLoginResponse/properties/data/oneOf");
        assertThat(data.toString()).contains("/Access", "/Challenge");
        assertThat(api.at("/components/schemas/Challenge/properties").propertyNames()).contains("mfaChallenge", "mfaMethods");
        assertThat(api.at("/components/schemas/Access/properties").propertyNames()).contains("token", "sessionId")
                .doesNotContain("refreshToken");
        for (var path : new String[]{"/api/auth/mfa/challenge/verify", "/api/auth/login-code/login"}) {
            assertThat(paths.path(path).path("post").path("responses").path("200").toString()).contains("/RAccess");
        }
        assertThat(paths.path("/api/file/get").path("get").at("/responses/404").toString()).contains("13002");
        assertThat(paths.path("/api/file/direct/complete").path("post").path("responses").propertyNames())
                .contains("404", "409", "410", "413", "503");
    }

    private JsonNode document(String path) throws Exception {
        var response = get(path);
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return JsonMapper.shared().readTree(response.body());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept-Language", path.equals("/v3/api-docs") ? "zh-CN" : "en-US").build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void startupDiagnosticsContainTheSameFieldsInTheHostLanguage() {
        String banner = logs.resolve("app.message.log.startup", "Freesia", "8080", "test", "12345", "12:00:00");
        assertThat(banner).contains("Freesia", "8080", "test", "12345", "12:00:00").doesNotContain("{0}");
        if (Locale.getDefault(Locale.Category.DISPLAY).getLanguage().equals("zh")) {
            assertThat(banner).contains("启动成功", "运行配置", "启动耗时");
        } else {
            assertThat(banner).contains("START SUCCESS", "Profile", "Total time");
        }
    }

    @Test
    void theStartupModuleLoadsBusinessEndpointsAndTranslationsFromTheSystemDependency() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        var product = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/product")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(product.statusCode()).isEqualTo(200);
        assertThat(product.body()).contains("\"productName\":\"Freesia\"", "\"applicationName\":\"Freesia Admin\"");
        var login = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
                        .header("Accept-Language", "en").header("Content-Type", "application/json")
                        .header("X-Freesia-CSRF", "1")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"userName\":\"unknown-assembly-account\",\"password\":\"not-a-real-password\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(400);
        assertThat(login.body()).isEqualTo("{\"code\":10001,\"msg\":\"Incorrect username, security email or password.\",\"data\":null}");
        assertThat(login.headers().firstValue("X-Trace-Id")).isPresent();
    }

    @Test
    void standardCacheManagerIsAvailableForExplicitUse() {
        CacheManager manager = cacheManagers.getIfAvailable();
        assertThat(manager).as("the configured standard cache manager exists at startup").isNotNull();
        Cache cache = manager.getCache("foundation-probe");
        assertThat(cache).isNotNull();
        try {
            cache.put("key", "explicit-value");
            assertThat(cache.get("key", String.class)).isEqualTo("explicit-value");
            cache.evict("key");
            assertThat(cache.get("key")).isNull();
        } finally {
            cache.clear();
        }
    }

    @Test
    void migrationsRunAndSpringOwnsTheOnlyTransactionManager() {
        assertThat(transactionManager).isExactlyInstanceOf(JdbcTransactionManager.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name = 'freesia'").query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void aFreshMigrationRunnerReusesHistoryAfterTheAccountSchemaExists() {
        var restarted = Flyway.configure().configuration(flyway.getConfiguration()).load();

        assertThat(restarted.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.sql("SELECT table_schema FROM information_schema.tables WHERE table_name = 'flyway_schema_history'")
                .query(String.class).list()).containsExactly("public");
    }

    @Test
    void sessionStateIsWrittenToValkeyNotToProcessMemory() {
        SaManager.getSaTokenDao().set("freesia:foundation-probe", "session-value", 60);
        try {
            assertThat(valkey.opsForValue().get("freesia:foundation-probe")).isEqualTo("session-value");
        } finally {
            SaManager.getSaTokenDao().delete("freesia:foundation-probe");
        }
    }

    @Test
    void failuresOutsideAnyModuleStillUseTheResponseEnvelopeInTheDefaultLanguage() throws Exception {
        var response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/nowhere")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEqualTo("{\"code\":404,\"msg\":\"内容不存在，请刷新列表。\",\"data\":null}");
        assertThat(response.headers().firstValue("X-Trace-Id")).isPresent();
    }

    @Test
    void applicationErrorsNegotiateRegionalLanguagesWithoutLeakingLanguageAcrossRequests() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        URI missing = URI.create("http://localhost:" + port + "/api/nowhere");
        var english = client.send(HttpRequest.newBuilder(missing).header("Accept-Language", "en-US").build(),
                HttpResponse.BodyHandlers.ofString());
        var chinese = client.send(HttpRequest.newBuilder(missing).header("Accept-Language", "zh,en;q=0.5").build(),
                HttpResponse.BodyHandlers.ofString());
        var unsupported = client.send(HttpRequest.newBuilder(missing).header("Accept-Language", "fr-FR").build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(english.statusCode()).isEqualTo(404);
        assertThat(english.body()).isEqualTo("{\"code\":404,\"msg\":\"This content could not be found. Refresh the list.\",\"data\":null}");
        assertThat(chinese.statusCode()).isEqualTo(404);
        assertThat(chinese.body()).isEqualTo("{\"code\":404,\"msg\":\"内容不存在，请刷新列表。\",\"data\":null}");
        assertThat(unsupported.body()).isEqualTo(chinese.body());
    }
}
