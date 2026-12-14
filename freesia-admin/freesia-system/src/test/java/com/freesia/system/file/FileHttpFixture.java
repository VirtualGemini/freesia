package com.freesia.system.file;

import com.freesia.system.SystemTestApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.net.Socket;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP, CLI and isolated storage. SQL is used only to arrange or synchronize controlled faults. */
abstract class FileHttpFixture {
    private static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:18.4");
    private static final GenericContainer<?> VK = new GenericContainer<>("valkey/valkey:8.1.6-alpine").withExposedPorts(6379);
    static { PG.start(); VK.start(); }

    private static final String FILE_KEY = Base64.getEncoder().encodeToString(new java.security.SecureRandom().generateSeed(32));
    @DynamicPropertySource static void config(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", PG::getJdbcUrl);
        p.add("spring.datasource.username", PG::getUsername);
        p.add("spring.datasource.password", PG::getPassword);
        p.add("spring.data.redis.host", VK::getHost);
        p.add("spring.data.redis.port", VK::getFirstMappedPort);
        p.add("spring.data.redis.password", () -> "");
        p.add("freesia.file.root", () -> objects.toString());
        p.add("freesia.file.credentials.current", () -> "v1");
        p.add("freesia.file.credentials.keys.v1", () -> FILE_KEY);
        p.add("freesia.file.max-size", () -> "2MB");
    }
    @LocalServerPort int port;
    @TempDir static Path dir;
    static final Path objects = Path.of("target", "storage-" + UUID.randomUUID()).toAbsolutePath();
    @AfterAll static void cleanRoot() throws Exception {
        if (Files.isDirectory(objects)) try (var paths = Files.walk(objects)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String owner;
    private static final String INITIAL = UUID.randomUUID().toString();
    private static boolean bootstrapped;
    private final Map<String, String> permissions = new HashMap<>();

    @BeforeAll void signIn() throws Exception {
        synchronized (FileHttpFixture.class) {
            if (!bootstrapped) {
                Path secret = dir.resolve("initial-password");
                Files.writeString(secret, INITIAL);
                var bootstrap = application(dir.resolve("bootstrap.log"), "bootstrap-admin", "--username=file-owner", "--password-file=" + secret);
                boolean finished = bootstrap.waitFor(45, TimeUnit.SECONDS);
                if (!finished) bootstrap.destroyForcibly().waitFor();
                assertThat(finished).isTrue();
                assertThat(bootstrap.exitValue()).isZero();
                bootstrapped = true;
            }
        }
        owner = data(call("POST", "/api/auth/login", null, Map.of("userName", "file-owner", "password", INITIAL))).path("token").asString();
        for (var option : data(call("GET", "/api/role/permission-options", owner, null)))
            permissions.put(option.path("authMark").asString(""), option.path("id").asString());
    }

    HttpResponse<String> updateStorage(String id, int type, Map<String, ?> settings) throws Exception {
        return call("PUT", "/api/file-config/update", owner, Map.of("id", id, "name", "remote", "storage", type,
                "config", json.writeValueAsString(settings)));
    }

    String createStorage(String name, int storage, Map<String, ?> config) throws Exception {
        return data(call("POST", "/api/file-config/create", owner,
                Map.of("name", name, "storage", storage, "config", json.writeValueAsString(config)))).asString();
    }

    JsonNode data(HttpResponse<String> r) {
        assertThat(r.statusCode()).as("%s: %s", r.uri().getPath(), r.body()).isEqualTo(200);
        return json.readTree(r.body()).path("data");
    }
    void error(HttpResponse<String> r, int status, int code) {
        assertThat(r.statusCode()).isEqualTo(status);
        assertThat(json.readTree(r.body()).path("code").asInt()).isEqualTo(code);
        assertThat(r.headers().firstValue("X-Trace-Id")).isPresent();
    }
    HttpResponse<String> call(String method, String path, String token, Object body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20))
                .header("Accept-Language", "en").header("X-Freesia-CSRF", "1");
        if (token != null) req.header("Authorization", token);
        if (body != null) req.header("Content-Type", "application/json");
        return http.send(req.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }

    void use(String id) throws Exception {
        data(call("PUT", "/api/file-config/update-master?id=" + id, owner, null));
    }

    HttpResponse<String> upload(String token, String name, byte[] bytes) throws Exception {
        return sendBytes(token, "/api/file/upload?name=" + name, bytes);
    }
    HttpResponse<String> sendBytes(String token, String url, byte[] bytes) throws Exception {
        var request = binary(token, url).POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    HttpRequest.Builder binary(String token, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", token).header("Content-Type", "application/octet-stream")
                .timeout(Duration.ofSeconds(20));
    }

    String organization(String parent, String code) throws Exception {
        return data(call("POST", "/api/organization", owner, Map.of("parentId", parent, "code", code, "name", code, "sort", 0))).asString();
    }
    String role(String code, String scope, String... marks) throws Exception {
        var ids = Arrays.stream(marks).map(permissions::get).toList();
        return data(call("POST", "/api/role", owner, Map.of("roleCode", code, "roleName", code, "description", "",
                "enabled", true, "dataScope", scope, "customOrganizationIds", List.of(), "menuIds", ids, "grantMenuIds", List.of()))).asString();
    }
    record User(String id, String token) {}
    User account(String name, String organization, String... roles) throws Exception {
        return createAccount(name, UUID.randomUUID().toString(), organization, roles);
    }
    User createAccount(String name, String password, String organization, String... roles) throws Exception {
        Map<String, Object> fields = new HashMap<>(Map.of("username", name, "password", password, "roleIds", List.of(roles)));
        fields.put("organizationId", organization);
        String id = data(call("POST", "/api/account", owner, fields)).asString();
        String token = data(call("POST", "/api/auth/login", null, Map.of("userName", name, "password", password))).path("token").asString();
        return new User(id, token);
    }

    long entries(Path directory) throws Exception {
        if (!Files.isDirectory(directory)) return 0;
        try (var files = Files.list(directory)) { return files.count(); }
    }

    boolean hasContent(Path directory) throws Exception { return entries(directory) != 0; }

    void awaitEntries(Path directory, int count) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (entries(directory) < count && System.nanoTime() < deadline) Thread.sleep(20);
        assertThat(entries(directory)).isEqualTo(count);
    }

    private Process application(Path output, String... options) throws Exception {
        var args = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")), SystemTestApplication.class.getName()));
        args.addAll(List.of(options));
        args.addAll(List.of("--spring.profiles.active=test", "--spring.datasource.url=" + PG.getJdbcUrl(),
                "--spring.datasource.username=" + PG.getUsername(), "--spring.datasource.password=" + PG.getPassword(),
                "--spring.data.redis.host=" + VK.getHost(), "--spring.data.redis.port=" + VK.getFirstMappedPort(),
                "--spring.data.redis.password=", "--spring.main.banner-mode=off", "--freesia.file.root=" + objects));
        var builder = new ProcessBuilder(args).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("FREESIA_FILE_CREDENTIALS_CURRENT", "v1");
        builder.environment().put("FREESIA_FILE_CREDENTIALS_KEYS_V1", FILE_KEY);
        // Only a separate JVM can switch to v2. The original node deliberately has v1 only.
        if (args.contains("--freesia.file.credentials.current=v2")) {
            builder.environment().put("FREESIA_FILE_CREDENTIALS_KEYS_V2",
                    Base64.getEncoder().encodeToString(new java.security.SecureRandom().generateSeed(32)));
        }
        return builder.start();
    }
    private int waitForHttp(Process process, Path output) throws Exception {
        var started = java.util.regex.Pattern.compile("Tomcat started on port (\\d+)");
        long end = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (process.isAlive() && System.nanoTime() < end) {
            var match = started.matcher(Files.readString(output));
            if (match.find()) return Integer.parseInt(match.group(1));
            Thread.sleep(80);
        }
        throw new AssertionError("Second test server did not start");
    }

    String reconcile(String config, boolean success) throws Exception {
        return recoveryCommand(success, "--config-id=" + config, "--confirm-writers-stopped");
    }
    String recoveryCommand(boolean success, String... options) throws Exception {
        Path log = dir.resolve("recover-" + UUID.randomUUID() + ".log");
        var arguments = new ArrayList<>(List.of("reconcile-file-operations"));
        arguments.addAll(List.of(options));
        var process = application(log, arguments.toArray(String[]::new));
        boolean finished = process.waitFor(40, TimeUnit.SECONDS);
        if (!finished) process.destroyForcibly().waitFor();
        assertThat(finished).isTrue();
        assertThat(process.exitValue() == 0).isEqualTo(success);
        return Files.readString(log);
    }

    record TestServer(Process process, int port) implements AutoCloseable {
        @Override public void close() throws InterruptedException {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    TestServer secondServer(String... options) throws Exception {
        Path output = dir.resolve("writer-" + UUID.randomUUID() + ".log");
        var args = new ArrayList<>(List.of("--server.address=127.0.0.1", "--server.port=0"));
        args.addAll(List.of(options));
        var writer = application(output, args.toArray(String[]::new));
        try {
            return new TestServer(writer, waitForHttp(writer, output));
        } catch (Exception | AssertionError failed) {
            writer.destroyForcibly().waitFor();
            throw failed;
        }
    }

    Connection faultConnection() throws SQLException {
        return DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
    }

    // Hold physical removal after the business reservation, outside its transaction.
    void crashDuringDeletion(TestServer writer, String remove, String detail) throws Exception {
        try (var db = faultConnection(); var sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.execute("LOCK TABLE freesia.sys_file_content IN SHARE MODE");
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + writer.port() + remove))
                    .header("Authorization", owner).DELETE().timeout(Duration.ofSeconds(12)).build();
            var deletion = http.sendAsync(request, HttpResponse.BodyHandlers.discarding());
            try {
                long end = System.nanoTime() + Duration.ofSeconds(8).toNanos();
                while (System.nanoTime() < end && !deletion.isDone()
                        && !data(call("GET", detail, owner, null)).path("state").asString().equals("DELETING")) {
                    Thread.sleep(20);
                }
                assertThat(data(call("GET", detail, owner, null)).path("state").asString()).isEqualTo("DELETING");
                error(call("DELETE", remove, owner, null), 409, 13009);
                writer.close();
            } finally {
                deletion.cancel(true);
                db.rollback();
            }
        }
    }

    record PartialUpload(Socket socket, int remaining) implements AutoCloseable {
        String finish() throws IOException {
            socket.getOutputStream().write(new byte[remaining]);
            socket.getOutputStream().flush();
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
        String interrupt() throws IOException {
            socket.shutdownOutput();
            return new String(socket.getInputStream().readAllBytes(), US_ASCII);
        }
        @Override public void close() throws IOException { socket.close(); }
    }

    PartialUpload partialUpload(int server, String name, String token, int length, int sent) throws IOException {
        var socket = new Socket("127.0.0.1", server);
        try {
            socket.setSoTimeout(15000);
            var sender = socket.getOutputStream();
            String headers = "POST /api/file/upload?name=" + name + " HTTP/1.1\r\nHost: 127.0.0.1:" + server
                    + "\r\nAuthorization: " + token + "\r\nContent-Type: application/octet-stream"
                    + "\r\nContent-Length: " + length + "\r\nConnection: close\r\nExpect: 100-continue\r\n\r\n";
            sender.write(headers.getBytes(US_ASCII));
            sender.flush();
            // No final response can arrive until we send the body. Consume the full interim header.
            var interim = new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII));
            assertThat(interim.readLine()).startsWith("HTTP/1.1 100");
            while (!interim.readLine().isEmpty()) { /* optional interim headers */ }
            sender.write(new byte[sent]);
            sender.flush();
            return new PartialUpload(socket, length - sent);
        } catch (IOException | RuntimeException | AssertionError failed) {
            socket.close();
            throw failed;
        }
    }

    PartialUpload partialDatabaseUpload(int server, String name) throws Exception {
        return startedUpload(server, name, "sys_file_content", "NEW.chunk_no=0");
    }

    PartialUpload partialRemoteUpload(String name) throws Exception {
        return startedUpload(port, name, "sys_file_object", "NEW.purpose='FILE'");
    }

    // HTTP 100 Continue can precede reservation. Wait for the test store to commit before changing targets.
    private PartialUpload startedUpload(int server, String name, String table, String condition) throws Exception {
        try (var signal = faultConnection(); var sql = signal.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.signal_upload() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN NOTIFY upload_started; RETURN NEW; END $$;
                    CREATE TRIGGER signal_write AFTER INSERT ON freesia.%s
                    FOR EACH ROW WHEN (%s) EXECUTE FUNCTION freesia.signal_upload();
                    LISTEN upload_started
                    """.formatted(table, condition));
            try {
                var upload = partialUpload(server, name, owner, 1048576, 600 * 1024);
                try {
                    assertThat(signal.unwrap(org.postgresql.PGConnection.class).getNotifications(8000)).isNotEmpty();
                    return upload;
                } catch (Exception | AssertionError failed) {
                    upload.close();
                    throw failed;
                }
            } finally {
                sql.execute("DROP TRIGGER signal_write ON freesia." + table + "; DROP FUNCTION freesia.signal_upload()");
            }
        }
    }
}
