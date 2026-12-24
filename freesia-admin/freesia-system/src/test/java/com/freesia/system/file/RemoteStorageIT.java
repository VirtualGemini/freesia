package com.freesia.system.file;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Run via src/test/fixtures/storage/run.py. All services and credentials are disposable and local. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RemoteStorageIT extends FileHttpFixture {
    private static String fixture(String file) throws Exception {
        return Files.readString(Path.of(System.getenv("FREESIA_STORAGE_FIXTURES"), file)).strip();
    }
    private static int fixturePort(String service) throws Exception {
        return Integer.parseInt(fixture(service + "-port"));
    }
    private static int unavailablePort() throws Exception {
        try (var reserved = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return reserved.getLocalPort();
        }
    }
    private Map<String, Object> ftp(String mode, String path) throws Exception {
        return new HashMap<>(Map.of("host", "127.0.0.1", "port", fixturePort("ftp"), "username", "fixture",
                "password", fixture("ftp-test"), "mode", mode, "basePath", path));
    }
    private void lifecycle(int type, Map<String, Object> settings) throws Exception {
        String config = createStorage("storage-" + type, type, settings);
        String probe = "/api/file-config/test?id=" + config;
        data(call("POST", probe, owner, null));
        use(config);
        byte[] bytes = new byte[1024 * 1024 + 7];
        new Random(47).nextBytes(bytes);
        var file = data(upload(owner, "remote.bin", bytes));
        assertThat(file.path("size").asLong()).isEqualTo(bytes.length);
        String id = file.path("id").asString(), url = file.path("url").asString();
        assertThat(file.path("visibility").asString()).isEqualTo("private");
        assertThat(call("GET", url, null, null).statusCode()).isEqualTo(401);
        settings.keySet().removeAll(Set.of("username", "password", "accessKey", "accessSecret", "sessionToken"));
        settings.put("basePath", type == 20 ? "changed" : "/changed");
        data(updateStorage(config, type, settings));
        data(call("POST", probe, owner, null));
        var small = data(upload(owner, "same.bin", new byte[]{1,2}));
        error(upload(owner, "large.bin", new byte[2 * 1024 * 1024 + 1]), 413, 413);
        use(createStorage("switch-local", 10, Map.of("basePath", "local")));
        data(call("PUT", "/api/file-config/update-enabled?id=" + config + "&enabled=0", owner, null));
        error(call("DELETE", "/api/file-config/delete?id=" + config, owner, null), 409, 13003);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + url));
        assertThat(http.send(request.header("Authorization", owner).build(), HttpResponse.BodyHandlers.ofByteArray()).body())
                .isEqualTo(bytes);
        data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "public")));
        assertThat(http.send(HttpRequest.newBuilder(request.build().uri()).build(), HttpResponse.BodyHandlers.ofByteArray()).body())
                .isEqualTo(bytes);
        data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "private")));
        assertThat(call("GET", url, null, null).statusCode()).isEqualTo(401);
        assertThat(http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray()).body()).isEqualTo(bytes);
        data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "public")));
        assertThat(http.send(HttpRequest.newBuilder(request.build().uri()).build(), HttpResponse.BodyHandlers.ofByteArray()).body())
                .isEqualTo(bytes);
        data(call("DELETE", "/api/file/delete?id=" + small.path("id").asString(), owner, null));
        assertThat(data(call("DELETE", "/api/file/delete-batch?ids=" + id, owner, null)).get(0).path("deleted").asBoolean()).isTrue();
        data(call("DELETE", "/api/file-config/delete?id=" + config, owner, null));
    }
    @Test void ftpBothModesUseBinaryAndPreserveHistoricalDirectories() throws Exception {
        for (String mode : List.of("Active", "Passive")) lifecycle(11, ftp(mode, "/incoming/资料"));
    }
    @Test void ftpStageAndCleanupFailuresAreDistinct() throws Exception {
        var input = ftp("Passive", "/incoming");
        input.put("password", UUID.randomUUID().toString());
        var id = createStorage("auth", 11, input);
        error(call("POST", "/api/file-config/test?id=" + id, owner, null), 502, 13013);
        input.put("port", unavailablePort());
        data(updateStorage(id, 11, input));
        error(call("POST", "/api/file-config/test?id=" + id, owner, null), 502, 13012);
        for (var fault : Map.of("corrupt", 13006, "denydelete", 13007, "bothfail", 13011, "reject", 13005,
                "interrupt", 13005).entrySet()) {
            data(updateStorage(id, 11, ftp("Passive", "/" + fault.getKey())));
            var result = call("POST", "/api/file-config/test?id=" + id, owner, null);
            assertThat(result.body()).as(fault.getKey()).doesNotContain(fixture("ftp-test"));
            error(result, 502, fault.getValue());
        }
    }

    private String publicKey(String name) throws Exception {
        String[] parts = fixture(name + ".pub").split(" ");
        return parts[0] + " " + parts[1];
    }
    private Map<String, Object> sftp() throws Exception {
        return new HashMap<>(Map.of("host", "127.0.0.1", "port", fixturePort("sftp"), "username", "fixture",
                "password", fixture("sftp-test"), "hostKey", publicKey("host_key"), "basePath", "/incoming/资料"));
    }
    @Test void sftpRequiresThePinnedServerBeforeAuthentication() throws Exception {
        var settings = sftp();
        settings.put("hostKey", publicKey("other_key"));
        String id = createStorage("isolated-sftp", 12, settings);
        String probe = "/api/file-config/test?id=" + id;
        error(call("POST", probe, owner, null), 502, 13014);
        settings.put("hostKey", publicKey("host_key"));
        settings.put("password", UUID.randomUUID().toString());
        data(updateStorage(id, 12, settings));
        error(call("POST", probe, owner, null), 502, 13013);
        data(updateStorage(id, 12, sftp()));
        data(call("POST", probe, owner, null));
        settings.put("basePath", "/incoming/../changed");
        error(updateStorage(id, 12, settings), 400, 13001);
        settings.remove("hostKey");
        settings.put("basePath", "/incoming");
        error(updateStorage(id, 12, settings), 400, 13001);
        lifecycle(12, sftp());
    }

    private String endpoint() throws Exception { return "http://127.0.0.1:" + fixturePort("minio"); }
    private S3Client minioClient() throws Exception {
        return S3Client.builder().endpointOverride(URI.create(endpoint())).region(Region.US_EAST_1)
                .forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("fixtureS3", fixture("minio-test")))).build();
    }
    private Map<String, Object> minio() throws Exception {
        String secret = fixture("minio-test");
        String bucket = "files-" + UUID.randomUUID();
        try (var client = minioClient()) {
            client.createBucket(b -> b.bucket(bucket));
        }
        return new HashMap<>(Map.of("endpoint", endpoint(), "region", "us-east-1", "bucket", bucket,
                "accessKey", "fixtureS3", "accessSecret", secret, "basePath", "original/资料", "enablePathStyleAccess", true));
    }
    @Test void minioProxyUsesPrivateObjectsAndKeepsCredentialsWriteOnly() throws Exception {
        var settings = minio();
        String id = createStorage("minio", 20, settings);
        var detail = data(call("GET", "/api/file-config/get?id=" + id, owner, null));
        assertThat(detail.toString()).doesNotContain("fixtureS3", fixture("minio-test"), "accessSecret", "accessKey", "sessionToken");
        assertThat(detail.path("config").path("enablePathStyleAccess").asBoolean()).isTrue();
        settings.remove("accessSecret");
        error(updateStorage(id, 20, settings), 400, 13001);
        settings.remove("accessKey");
        data(updateStorage(id, 20, settings));
        data(call("POST", "/api/file-config/test?id=" + id, owner, null));
        settings.put("endpoint", "http://localhost:" + fixturePort("minio"));
        error(updateStorage(id, 20, settings), 400, 13001);
        lifecycle(20, minio());
    }

    private static final String SIGN = "/api/file/signed-download?id=";
    private static final String APPLY = "/api/file/direct";
    private static final String COMPLETE = "/api/file/direct/complete?id=";
    private HttpResponse<String> put(String url, String value) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("If-None-Match", "*")
                .PUT(HttpRequest.BodyPublishers.ofString(value)).build(), HttpResponse.BodyHandlers.ofString());
    }
    @Test void directPutIsDistinctFromRegistrationAndCannotOverwriteCompletedFiles() throws Exception {
        use(createStorage("direct", 20, minio()));
        assertThat(data(call("GET", APPLY + "/available", owner, null)).asBoolean()).isTrue();
        var ticket = data(call("POST", APPLY, owner, Map.of("name", "sample.txt", "size", 5)));
        String url = ticket.path("url").asString(), upload = ticket.path("id").asString();
        assertThat(url.contains("X-Amz-Expires=1800")).isTrue();
        assertThat(put(url, "first").statusCode()).isEqualTo(200);
        var result = data(call("POST", COMPLETE + upload, owner, null));
        assertThat(result.path("visibility").asString()).isEqualTo("private");
        String id = result.path("id").asString();
        assertThat(data(call("POST", COMPLETE + upload, owner, null))).isEqualTo(result);
        assertThat(put(url, "other").statusCode()).isEqualTo(412);
        String signed = data(call("POST", SIGN + id, owner, null)).path("url").asString();
        assertThat(signed.contains("X-Amz-Expires=1800")).isTrue();
        var response = http.send(HttpRequest.newBuilder(URI.create(signed)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.body()).isEqualTo("first");
        assertThat(response.headers().firstValue("Content-Disposition").orElse("")).contains("attachment");
        assertThat(data(call("GET", "/api/file/get?id=" + id, owner, null)).path("url").asString()).isEqualTo("/api/file/download?id=" + id);
        data(call("DELETE", "/api/file/delete?id=" + id, owner, null));
        error(call("POST", SIGN + id, owner, null), 404, 13002);
    }

    @Test void directRegistrationRechecksCurrentAccountTargetSizeAndConcurrentCompletion() throws Exception {
        var settings = minio();
        String config = createStorage("direct-changes", 20, settings);
        use(config);
        var request = Map.of("name", "single-direct.txt", "size", 5);
        var reservation = data(call("POST", APPLY, owner, request));
        String id = reservation.path("id").asString(), url = reservation.path("url").asString();
        error(call("POST", COMPLETE + id, owner, null), 409, 13017);
        error(call("POST", APPLY, owner, Map.of("name", "too-big", "size", 2097153)), 413, 413);
        String role = role("DIRECT_USER", "SELF", "system:file:upload", "system:file:download");
        var user = account("direct-owner", null, role);
        error(call("POST", COMPLETE + id, user.token(), null), 404, 13002);
        assertThat(put(url, "first").statusCode()).isEqualTo(200);
        var other = createStorage("different", 1, Map.of());
        use(other);
        assertThat(data(call("GET", APPLY + "/available", owner, null)).asBoolean()).isFalse();
        error(call("POST", COMPLETE + id, owner, null), 409, 13009);
        use(config);
        try (var tasks = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a = tasks.submit(() -> data(call("POST", COMPLETE + id, owner, null)));
            var b = tasks.submit(() -> data(call("POST", COMPLETE + id, owner, null)));
            var file = a.get();
            assertThat(b.get()).isEqualTo(file);
            assertThat(file.path("id").asString()).isNotEqualTo(id);
            error(call("POST", SIGN + file.path("id").asString(), user.token(), null), 404, 13002);
        }
        assertThat(data(call("GET", "/api/file/page?name=single-direct.txt", owner, null)).path("total").asInt()).isOne();
        var changed = data(call("POST", APPLY, owner, request));
        assertThat(put(changed.path("url").asString(), "first").statusCode()).isEqualTo(200);
        settings.put("basePath", "moved");
        data(updateStorage(config, 20, settings));
        error(call("POST", COMPLETE + changed.path("id").asString(), owner, null), 409, 13009);
        var revoked = data(call("POST", APPLY, user.token(), request));
        assertThat(put(revoked.path("url").asString(), "first").statusCode()).isEqualTo(200);
        data(call("PUT", "/api/role/" + role + "/status", owner, Map.of("enabled", false)));
        assertThat(call("POST", COMPLETE + revoked.path("id").asString(), user.token(), null).statusCode()).isIn(401, 403);
        assertThat(data(call("GET", "/api/file/page?name=single-direct.txt", owner, null)).path("total").asInt()).isOne();
    }

    @Test void expiredPutCannotBeCompletedAndStagingIsReclaimedWithoutDeletingRegisteredData() throws Exception {
        var target = minio();
        String config = createStorage("expiring", 20, target);
        use(config);
        try (var peer = secondServer("--freesia.file.signature-seconds=2", "--freesia.file.cleanup-ms=500", "--freesia.file.cleanup-grace-seconds=0")) {
            int original = port;
            try {
                port = peer.port();
                var ready = data(call("POST", APPLY, owner, Map.of("name", "kept.txt", "size", 4)));
                assertThat(put(ready.path("url").asString(), "kept").statusCode()).isEqualTo(200);
                String complete = COMPLETE + ready.path("id").asString();
                var saved = data(call("POST", complete, owner, null));
                String get = saved.path("url").asString();
                var request = data(call("POST", APPLY, owner, Map.of("name", "expired.txt", "size", 5)));
                String link = request.path("url").asString();
                var signed = data(call("POST", SIGN + saved.path("id").asString(), owner, null)).path("url").asString();
                assertThat(put(link, "first").statusCode()).isEqualTo(200);
                Thread.sleep(3300);
                assertThat(http.send(HttpRequest.newBuilder(URI.create(signed)).build(), HttpResponse.BodyHandlers.discarding())
                        .statusCode()).isEqualTo(403);
                var expired = call("POST", COMPLETE + request.path("id").asString(), owner, null);
                error(expired, 410, 13016);
                assertThat(json.readTree(expired.body()).path("msg").asString()).isEqualTo("Upload failed.");
                // A lost completion response can still be recovered after the signed PUT expires.
                assertThat(data(call("POST", complete, owner, null))).isEqualTo(saved);
                assertThat(call("GET", get, owner, null).body()).isEqualTo("kept");
                data(call("DELETE", "/api/file/delete?id=" + saved.path("id").asString(), owner, null));
                data(call("PUT", "/api/file-config/update-enabled?id=" + config + "&enabled=0", owner, null));
                long end = System.nanoTime() + java.time.Duration.ofSeconds(5).toNanos();
                HttpResponse<String> deletion;
                do {
                    deletion = call("DELETE", "/api/file-config/delete?id=" + config, owner, null);
                    if (deletion.statusCode() != 409) break;
                    Thread.sleep(300);
                } while (System.nanoTime() < end);
                data(deletion);
            } finally { port = original; }
        }
    }

    @Test void aNodeWithBothDeploymentKeysCanReadAndResealWithoutMovingExistingFiles() throws Exception {
        var settings = ftp("Passive", "/key-rotation");
        String config = createStorage("file-key-rotation", 11, settings);
        use(config);
        var originalFile = data(upload(owner, "retained.txt", "retained".getBytes()));
        String read = originalFile.path("url").asString(), probe = "/api/file-config/test?id=" + config;
        int original = port;
        try (var peer = secondServer("--freesia.file.credentials.current=v2")) {
            port = peer.port();
            assertThat(call("GET", read, owner, null).body()).isEqualTo("retained");
            data(updateStorage(config, 11, settings));
            data(call("POST", probe, owner, null));
            port = original;
            error(call("POST", probe, owner, null), 503, 13015);
            port = peer.port();
            assertThat(call("GET", read, owner, null).body()).isEqualTo("retained");
            data(call("DELETE", "/api/file/delete?id=" + originalFile.path("id").asString(), owner, null));
            data(call("PUT", "/api/file-config/update-enabled?id=" + config + "&enabled=0", owner, null));
            data(call("DELETE", "/api/file-config/delete?id=" + config, owner, null));
        } finally { port = original; }
    }

    @Test void rotatingCredentialsAffectsTheNextReadEvenForAnOldDirectory() throws Exception {
        for (int type : List.of(11, 12, 20)) {
            var input = switch (type) {
                case 11 -> ftp("Passive", "/incoming");
                case 12 -> sftp();
                default -> minio();
            };
            String id = createStorage("rotation-" + type, type, input);
            use(id);
            String name = "rotation-" + type + ".bin";
            String field = type == 20 ? "accessSecret" : "password";
            Object saved;
            try (var transfer = partialRemoteUpload(name)) {
                data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
                saved = input.put(field, UUID.randomUUID().toString());
                input.put("basePath", type == 20 ? "changed" : "/changed");
                data(updateStorage(id, type, input));
                assertThat(transfer.finish()).startsWith("HTTP/1.1 200");
            }
            var file = data(call("GET", "/api/file/page?name=" + name, owner, null)).path("records").get(0);
            String read = file.path("url").asString();
            error(call("GET", read, owner, null), 502, 13006);
            String detail = data(call("GET", "/api/file-config/get?id=" + id, owner, null)).toString();
            assertThat(detail).doesNotContain(field, "username", "accessKey", "sessionToken");
            input.put(field, saved);
            data(updateStorage(id, type, input));
            assertThat(call("GET", read, owner, null).body()).hasSize(1048576);
            data(call("DELETE", "/api/file/delete?id=" + file.path("id").asString(), owner, null));
            data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
        }
    }

    @Test void omittingASessionTokenRetainsItAndClearingItRequiresAnExplicitChoice() throws Exception {
        var input = minio();
        String id = createStorage("temporary", 20, input);
        input.put("sessionToken", UUID.randomUUID().toString());
        data(updateStorage(id, 20, input));
        String use = "/api/file-config/update-master?id=" + id;
        error(call("PUT", use, owner, null), 503, 13004);
        input.remove("sessionToken");
        data(updateStorage(id, 20, input));
        error(call("PUT", use, owner, null), 503, 13004);
        input.keySet().removeAll(Set.of("accessKey", "accessSecret"));
        input.put("clearSessionToken", true);
        input.put("sessionToken", "conflicting");
        error(updateStorage(id, 20, input), 400, 13001);
        input.remove("sessionToken");
        data(updateStorage(id, 20, input));
        use(id);
        data(call("POST", "/api/file-config/test?id=" + id, owner, null));
    }

    private HttpResponse<String> chunked(String name, byte[] bytes) throws Exception {
        var request = binary(owner, "/api/file/upload?name=" + name).POST(HttpRequest.BodyPublishers
                .ofInputStream(() -> new java.io.ByteArrayInputStream(bytes))).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test void multipartProxyCompletesAllPartsAndAbortsAnOversizeChunkedUpload() throws Exception {
        var settings = minio();
        String bucket = (String) settings.get("bucket");
        use(createStorage("multipart", 20, settings));
        try (var peer = secondServer("--freesia.file.max-size=11MB"); var store = minioClient()) {
            int original = port;
            try {
                port = peer.port();
                byte[] bytes = new byte[10 * 1024 * 1024 + 13];
                new Random(47).nextBytes(bytes);
                var saved = data(chunked("three-parts.bin", bytes));
                var request = binary(owner, saved.path("url").asString()).GET().build();
                assertThat(http.send(request, HttpResponse.BodyHandlers.ofByteArray()).body()).isEqualTo(bytes);
                data(call("DELETE", "/api/file/delete?id=" + saved.path("id").asString(), owner, null));
                error(chunked("too-many.bin", new byte[11 * 1024 * 1024 + 1]), 413, 413);
                assertThat(store.listMultipartUploads(b -> b.bucket(bucket)).uploads()).isEmpty();
                assertThat(store.listObjectsV2(b -> b.bucket(bucket)).contents()).isEmpty();
            } finally { port = original; }
        }
    }

    @Test void chunkedOverflowInterruptionAndRegistrationFailureDoNotPublishRemoteObjects() throws Exception {
        for (int type : List.of(11, 12, 20)) {
            var config = switch (type) {
                case 11 -> ftp("Passive", "/incoming");
                case 12 -> sftp();
                default -> minio();
            };
            String id = createStorage("fault-" + type, type, config);
            use(id);
            String name = "failed-" + type + ".bin";
            error(chunked(name, new byte[2097153]), 413, 413);
            try (var transfer = partialUpload(port, name, owner, 1048576, 600 * 1024)) {
                assertThat(transfer.interrupt()).doesNotContain("HTTP/1.1 200");
            }
            try (var db = faultConnection(); var sql = db.createStatement()) {
                sql.execute("""
                        CREATE FUNCTION freesia.reject_remote() RETURNS trigger LANGUAGE plpgsql AS $$
                        BEGIN RETURN NULL; END $$;
                        CREATE TRIGGER reject_remote BEFORE INSERT ON freesia.sys_file
                        FOR EACH ROW EXECUTE FUNCTION freesia.reject_remote()
                        """);
                try { error(upload(owner, name, new byte[524288]), 503, 503); }
                finally { sql.execute("DROP TRIGGER reject_remote ON freesia.sys_file; DROP FUNCTION freesia.reject_remote()"); }
            }
            assertThat(data(call("GET", "/api/file/page?name=" + name, owner, null)).path("total").asInt()).isZero();
            data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
            data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
        }
    }

    @Test void completionChecksTheActualStagedSizeEvenIfTheProviderAcceptedUnexpectedBytes() throws Exception {
        var settings = minio();
        String bucket = (String) settings.get("bucket");
        use(createStorage("size-check", 20, settings));
        try (var provider = minioClient()) {
            for (int actual : List.of(4, 6, 2097153)) {
                var ticket = data(call("POST", APPLY, owner, Map.of("name", "misreported.txt", "size", 5)));
                var path = URI.create(ticket.path("url").asString()).getPath();
                String key = path.substring(("/" + bucket + "/").length());
                // Only the isolated storage fixture writes unexpected bytes. The client supplies just the ticket ID.
                provider.putObject(b -> b.bucket(bucket).key(key),
                        software.amazon.awssdk.core.sync.RequestBody.fromBytes(new byte[actual]));
                var response = call("POST", COMPLETE + ticket.path("id").asString(), owner, null);
                if (actual == 2097153) error(response, 413, 413);
                else error(response, 409, 13017);
            }
            assertThat(data(call("GET", "/api/file/page?name=misreported.txt", owner, null)).path("total").asInt()).isZero();
            assertThat(provider.listObjectsV2(b -> b.bucket(bucket)).contents()).hasSize(3);
        }
    }

    @Test void previouslySignedBytesRemainAvailableButRevocationAndAccountDisableBlockNewActions() throws Exception {
        use(createStorage("sign-check", 20, minio()));
        String role = role("SIGNED_READER", "SELF", "system:file:download", "system:file:upload");
        var reader = account("signed-reader", null, role);
        var file = data(upload(reader.token(), "read.txt", "content".getBytes()));
        String id = file.path("id").asString(), url = file.path("url").asString();
        data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "public")));
        assertThat(call("GET", url, null, null).body()).isEqualTo("content");
        String signed = data(call("POST", SIGN + id, reader.token(), null)).path("url").asString();
        data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "private")));
        assertThat(call("GET", url, null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", url, reader.token(), null).body()).isEqualTo("content");
        var ticket = data(call("POST", APPLY, reader.token(), Map.of("name", "inactive.txt", "size", 5)));
        assertThat(put(ticket.path("url").asString(), "first").statusCode()).isEqualTo(200);
        data(call("PUT", "/api/account/" + reader.id() + "/status", owner, Map.of("enabled", false)));
        assertThat(call("POST", SIGN + id, reader.token(), null).statusCode()).isIn(401, 403);
        assertThat(call("POST", COMPLETE + ticket.path("id").asString(), reader.token(), null).statusCode()).isIn(401, 403);
        assertThat(data(call("GET", "/api/file/page?name=inactive.txt", owner, null)).path("total").asInt()).isZero();
        assertThat(http.send(HttpRequest.newBuilder(URI.create(signed)).build(), HttpResponse.BodyHandlers.ofString()).body())
                .isEqualTo("content");
    }

    @Test void minioRejectingCredentialsBeforeTheWriteDoesNotLeaveAFictitiousReference() throws Exception {
        var input = minio();
        input.put("accessSecret", UUID.randomUUID().toString());
        String id = createStorage("rejected", 20, input);
        var result = call("POST", "/api/file-config/test?id=" + id, owner, null);
        error(result, 502, 13013);
        input.put("endpoint", "http://127.0.0.1:" + unavailablePort());
        data(updateStorage(id, 20, input));
        error(call("POST", "/api/file-config/test?id=" + id, owner, null), 502, 13012);
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void aSilentPeerTimesOutBeforeWritingAndDoesNotKeepAConfigurationInUse() throws Exception {
        for (int type : List.of(11, 12)) {
            try (var silent = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                silent.setSoTimeout(2000);
                var input = type == 11 ? ftp("Passive", "/incoming") : sftp();
                input.put("port", silent.getLocalPort());
                String id = createStorage("silent-" + type, type, input);
                error(call("POST", "/api/file-config/test?id=" + id, owner, null), 502, 13012);
                try (var peer = silent.accept()) {
                    peer.setSoTimeout(2000);
                    assertThat(peer.getInputStream().readNBytes(256).length).isLessThan(256);
                }
                data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
            }
        }
    }

    @Test void signedUploadsUseOnlyTheConfiguredPrefixAndCannotMixStagingWithPermanentFiles() throws Exception {
        var settings = minio();
        String id = createStorage("restricted-prefix", 20, settings);
        use(id);
        var ticket = data(call("POST", APPLY, owner, Map.of("name", "prefix.txt", "size", 5)));
        String url = ticket.path("url").asString();
        assertThat(URI.create(url).getPath()).startsWith("/" + settings.get("bucket") + "/original/资料/.freesia-pending/");
        assertThat(put(url, "first").statusCode()).isEqualTo(200);
        var saved = data(call("POST", COMPLETE + ticket.path("id").asString(), owner, null));
        assertThat(call("GET", saved.path("url").asString(), owner, null).body()).isEqualTo("first");
        settings.put("basePath", "original/资料/.freesia-pending");
        error(updateStorage(id, 20, settings), 400, 13001);
    }

    @Test void aServerDenyingRemovalLeavesAnAuditableProbeAndAnUnreadableRetryableFile() throws Exception {
        var denied = sftp();
        denied.put("port", fixturePort("no-remove"));
        for (int type : List.of(11, 12)) {
            String id = createStorage("deny-remove-" + type, type,
                    type == 11 ? ftp("Passive", "/denydelete") : denied);
            String probe = "/api/file-config/test?id=" + id;
            var before = data(call("GET", "/api/file/page", owner, null)).path("total");
            error(call("POST", probe, owner, null), 502, 13007);
            assertThat(data(call("GET", "/api/file/page", owner, null)).path("total")).isEqualTo(before);
            var audit = data(call("GET", "/api/log/operation/observations?targetId=" + id, owner, null)).get(0);
            assertThat(audit.path("action").asString()).isEqualTo("system:file-config:test");
            assertThat(audit.path("outcomeCode").asString()).isEqualTo("FILE_PROBE_CLEANUP");
            use(id);
            var saved = data(upload(owner, "retained-" + type + ".txt", "retained".getBytes()));
            String file = saved.path("id").asString();
            error(call("DELETE", "/api/file/delete?id=" + file, owner, null), 502, 13007);
            assertThat(data(call("GET", "/api/file/get?id=" + file, owner, null)).path("state").asString()).isEqualTo("DELETE_FAILED");
            error(call("GET", saved.path("url").asString(), owner, null), 409, 13009);
            data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
            error(call("DELETE", "/api/file-config/delete?id=" + id, owner, null), 409, 13003);
        }
    }

    @Test void aRejectedCompletionAuditsThePendingObjectAndDoesNotCreateAFile() throws Exception {
        use(createStorage("rejected-complete", 20, minio()));
        var ticket = data(call("POST", APPLY, owner, Map.of("name", "no-object.txt", "size", 5)));
        String pending = ticket.path("id").asString();
        var incomplete = call("POST", COMPLETE + pending, owner, null);
        error(incomplete, 409, 13017);
        assertThat(json.readTree(incomplete.body()).path("msg").asString()).isEqualTo("Upload failed.");
        var audit = data(call("GET", "/api/log/operation/observations?targetId=" + pending, owner, null)).get(0);
        assertThat(audit.path("targetType").asString()).isEqualTo("FILE_OBJECT");
        assertThat(audit.path("outcomeCode").asString()).isEqualTo("FILE_INCOMPLETE");
        error(call("GET", "/api/file/get?id=" + pending, owner, null), 404, 13002);
        assertThat(put(ticket.path("url").asString(), "first").statusCode()).isEqualTo(200);
        var result = data(call("POST", COMPLETE + pending, owner, null));
        assertThat(data(call("POST", COMPLETE + pending, owner, null))).isEqualTo(result);
        var registered = data(call("GET", "/api/log/operation/observations?targetId=" + result.path("id").asString(), owner, null));
        assertThat(registered.size()).isOne();
        assertThat(registered.get(0).path("action").asString()).isEqualTo("system:file:upload");
        assertThat(registered.get(0).path("targetType").asString()).isEqualTo("FILE");
    }

    @Test void concurrentCompletionsAuditOnlyTheOneFileTheyActuallyRegistered() throws Exception {
        use(createStorage("race-audit", 20, minio()));
        var ticket = data(call("POST", APPLY, owner, Map.of("name", "race-audit.txt", "size", 5)));
        String complete = COMPLETE + ticket.path("id").asString();
        assertThat(put(ticket.path("url").asString(), "first").statusCode()).isEqualTo(200);
        // Reject an attempt to manufacture a success receipt for an unregistered file.
        try (var db = faultConnection(); var sql = db.createStatement();
             var tasks = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            sql.execute("""
                    CREATE FUNCTION freesia.refuse_phantom() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                      IF NOT EXISTS (SELECT 1 FROM freesia.sys_file WHERE id=NEW.target_id::uuid) THEN
                        RAISE EXCEPTION 'No such registered file';
                      END IF;
                      RETURN NEW;
                    END $$;
                    CREATE TRIGGER refuse_phantom BEFORE INSERT ON freesia.sys_operation_log
                    FOR EACH ROW WHEN (NEW.result=1 AND NEW.action='system:file:upload')
                    EXECUTE FUNCTION freesia.refuse_phantom()
                    """);
            try {
                var a = tasks.submit(() -> data(call("POST", complete, owner, null)));
                var b = tasks.submit(() -> data(call("POST", complete, owner, null)));
                assertThat(a.get()).isEqualTo(b.get());
                String registered = a.get().path("id").asString();
                var events = data(call("GET", "/api/log/operation/observations?targetId=" + registered, owner, null));
                assertThat(events.size()).isOne();
                assertThat(events.get(0).path("action").asString()).isEqualTo("system:file:upload");
            } finally {
                sql.execute("DROP TRIGGER refuse_phantom ON freesia.sys_operation_log; DROP FUNCTION freesia.refuse_phantom()");
            }
        }
    }

    @Test void ftpAStalledDataSocketCannotKeepAnUploadAndItsReservationOpenForever() throws Exception {
        var input = ftp("Passive", "/stalled");
        input.put("port", fixturePort("stall"));
        var id = createStorage("stalled", 11, input);
        use(id);
        // Drain the rest of this synthetic body on the peer so the HTTP client can read the rejection
        // instead of seeing a connection reset when Tomcat's default swallow limit is exceeded.
        try (var peer = secondServer("--freesia.file.max-size=16MB", "--server.tomcat.max-swallow-size=16MB")) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + peer.port() + "/api/file/upload?name=stalled.bin"))
                    .header("Authorization", owner).header("Content-Type", "application/octet-stream")
                    .timeout(java.time.Duration.ofSeconds(23)).POST(HttpRequest.BodyPublishers.ofByteArray(new byte[12 * 1024 * 1024])).build();
            error(http.send(request, HttpResponse.BodyHandlers.ofString()), 502, 13005);
        }
        assertThat(data(call("GET", "/api/file/page?name=stalled.bin", owner, null)).path("total").asInt()).isZero();
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }
}
