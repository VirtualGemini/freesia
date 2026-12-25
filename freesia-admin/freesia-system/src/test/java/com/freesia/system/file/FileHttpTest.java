package com.freesia.system.file;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.OperationAuditProbe;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Real HTTP and bootstrap command. No direct calls to file internals or IAM fixtures. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(FileHttpTest.AuditFault.class)
class FileHttpTest extends FileHttpFixture {
    @Test void remoteExamplesRequireCredentialsBeforeUseAndBindTheFirstSavedCredentials() throws Exception {
        for (int type : List.of(11, 12, 20)) {
            var records = data(call("GET", "/api/file-config/page?enabled=0&storage=" + type, owner, null)).path("records");
            var example = records.valueStream().filter(row -> row.path("config").toString().contains("example.invalid"))
                    .findFirst().orElseThrow();
            var id = example.path("id").asString();
            var settings = example.path("config");
            String enable = "/api/file-config/update-enabled?id=" + id + "&enabled=1";
            error(call("PUT", enable, owner, null), 503, 13015);
            error(call("PUT", "/api/file-config/update-master?id=" + id, owner, null), 503, 13015);
            error(call("POST", "/api/file-config/test?id=" + id, owner, null), 503, 13015);
            if (type == 12) {
                assertThat(settings.has("hostKey")).isFalse();
                continue;
            }
            var fields = new HashMap<String, Object>();
            settings.properties().forEach(entry -> fields.put(entry.getKey(), entry.getValue()));
            error(updateStorage(id, type, fields), 400, 13001);
            fields.put(type == 11 ? "username" : "accessKey", "example-user");
            fields.put(type == 11 ? "password" : "accessSecret", UUID.randomUUID().toString());
            data(updateStorage(id, type, fields));
            data(call("PUT", enable, owner, null));
            assertThat(data(call("GET", "/api/file-config/get?id=" + id, owner, null)).path("config")).isEqualTo(settings);
        }
    }

    @Test void ftpConfigurationDoesNotReturnCredentialsOrForwardThemToANewHost() throws Exception {
        var settings = new HashMap<String, Object>(Map.of("host", "ftp.example.test", "port", 2121,
                "username", "private-identity", "password", UUID.randomUUID().toString(), "mode", "Passive", "basePath", "/files"));
        String id = createStorage("remote", 11, settings);
        String get = "/api/file-config/get?id=" + id;
        var detail = data(call("GET", get, owner, null));
        assertThat(detail.path("config").path("mode").asString()).isEqualTo("Passive");
        assertThat(detail.toString()).doesNotContain("private-identity", (String) settings.get("password"), "password", "username");
        settings.remove("username"); settings.remove("password");
        settings.put("basePath", "/moved");
        data(updateStorage(id, 11, settings));
        settings.put("host", "different.example.test");
        error(updateStorage(id, 11, settings), 400, 13001);
        assertThat(data(call("GET", get, owner, null)).path("config").path("basePath").asString()).isEqualTo("/moved");
    }

    @Test void localConfigurationHasARealReadBackProbeAndAnExplicitDefault() throws Exception {
        String id = createStorage("local", 10, Map.of("basePath", "documents"));
        String get = "/api/file-config/get?id=" + id;
        assertThat(data(call("GET", get, owner, null)).path("master").asBoolean()).isFalse();
        assertThat(data(call("POST", "/api/file-config/test?id=" + id, owner, null)).asBoolean()).isTrue();
        try (var paths = Files.walk(objects.resolve("documents"))) {
            assertThat(paths.filter(Files::isRegularFile)).isEmpty();
        }
        data(call("PUT", "/api/file-config/update-master?id=" + id, owner, null));
        assertThat(data(call("GET", get, owner, null)).path("master").asBoolean()).isTrue();
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        assertThat(data(call("GET", get, owner, null)).path("master").asBoolean()).isFalse();
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
        assertThat(call("GET", get, owner, null).statusCode()).isEqualTo(404);
    }

    @Test void localUploadsStayPrivateAndPinnedToTheirOriginalDirectory() throws Exception {
        String id = createStorage("uploads", 10, Map.of("basePath", "before"));
        use(id);
        var page = data(call("GET", "/api/file-config/page?name=uploads&enabled=1", owner, null));
        assertThat(page.path("records").get(0).path("id").asString()).isEqualTo(id);
        var first = data(upload(owner, "sample.txt", "first".getBytes()));
        String url = first.path("url").asString();
        assertThat(first.path("visibility").asString()).isEqualTo("private");
        assertThat(call("GET", url, null, null).statusCode()).isEqualTo(401);
        data(call("PUT", "/api/file-config/update", owner, Map.of("id", id, "name", "uploads", "storage", 10,
                "config", json.writeValueAsString(Map.of("basePath", "after")))));
        var next = data(upload(owner, "sample.txt", "first".getBytes()));
        assertThat(next.path("id")).isNotEqualTo(first.path("id"));
        assertThat(Files.isDirectory(objects.resolve("after"))).isTrue();
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        error(upload(owner, "sample.txt", "another".getBytes()), 503, 13004);
        error(call("DELETE", "/api/file-config/delete?id=" + id, owner, null), 409, 13003);
        assertThat(call("GET", url, owner, null).body()).isEqualTo("first");
        var files = data(call("GET", "/api/file/page?name=sample.txt&sizeMinBytes=5&sizeMaxBytes=5&size=1", owner, null));
        assertThat(files.path("total").asInt()).isEqualTo(2);
        assertThat(files.path("records").get(0).path("id")).isEqualTo(next.path("id"));
        var second = data(call("GET", "/api/file/page?name=sample.txt&size=1&page=2", owner, null));
        assertThat(second.path("pages").asInt()).isEqualTo(2);
        assertThat(second.path("records").get(0)).isEqualTo(first);
        assertThat(data(call("GET", "/api/file/page?name=sample.txt&size=1&page=3", owner, null))
                .path("records").size()).isZero();
        assertThat(data(call("GET", "/api/file/get?id=" + first.path("id").asString(), owner, null))).isEqualTo(first);
    }

    @Test void postgresContentCrossesMultipleChunksAndSurvivesAnotherDefault() throws Exception {
        String id = createStorage("content", 1, Map.of());
        data(call("POST", "/api/file-config/test?id=" + id, owner, null));
        use(id);
        var bytes = new byte[1024 * 1024 + 19];
        new Random(47).nextBytes(bytes);
        var item = data(upload(owner, "multi.bin", bytes));
        assertThat(item.path("size").asLong()).isEqualTo(bytes.length);
        use(createStorage("other", 10, Map.of("basePath", "other")));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + item.path("url").asString()))
                .header("Authorization", owner).GET().build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.ofByteArray()).body()).isEqualTo(bytes);
        error(call("DELETE", "/api/file-config/delete?id=" + id, owner, null), 409, 13003);
    }

    @Test void globalFilesKeepSeparateRecordsAndUploadTimeOrganization() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String a = organization(root, "FILE_A"), b = organization(root, "FILE_B");
        String org = role("FILE_ORG", "ORG", "system:file:query", "system:file:upload", "system:file:download", "system:file-config:query");
        String self = role("FILE_SELF", "SELF", "system:file:query", "system:file:upload", "system:file:download");
        var zhang = account("zhang-san", a, org);
        var li = account("li-si", b, org);
        var colleague = account("reader-a", a, org);
        var solo = account("only-self", null, self);
        use(createStorage("snapshots", 1, Map.of()));
        byte[] identical = "same-content".getBytes();
        String one = data(upload(zhang.token(), "same.txt", identical)).path("id").asString();
        String two = data(upload(li.token(), "same.txt", identical)).path("id").asString();
        data(call("PUT", "/api/account/" + zhang.id() + "/organization", owner, Map.of("organizationId", b)));
        String three = data(upload(zhang.token(), "same.txt", identical)).path("id").asString();
        var four = data(upload(solo.token(), "same.txt", identical));
        assertThat(four.path("organizationId").isNull()).isTrue();
        assertThat(Set.of(one, two, three, four.path("id").asString())).hasSize(4);
        for (var viewer : List.of(colleague, li, zhang, solo)) expectFiles(viewer, four.path("id").asString(), three, two, one);
        assertThat(data(call("GET", "/api/file/get?id=" + one, colleague.token(), null)).path("organizationId").asString()).isEqualTo(a);
        data(call("GET", "/api/file/get?id=" + one, li.token(), null));
        var download = call("GET", "/api/file/download?id=" + three, colleague.token(), null);
        assertThat(download.body()).isEqualTo("same-content");
        String trace = download.headers().firstValue("X-Trace-Id").orElseThrow();
        var log = await().atMost(Duration.ofSeconds(5)).until(
                () -> data(call("GET", "/api/log/api/list?traceId=" + trace, owner, null)).path("records"),
                rows -> !rows.isEmpty());
        assertThat(log.get(0).path("httpStatus").asInt()).isEqualTo(200);
        assertThat(log.get(0).path("businessCode").isNull()).isTrue();
        data(call("GET", "/api/file-config/page", li.token(), null));
        error(call("DELETE", "/api/file/delete?id=" + three, li.token(), null), 403, 403);

        data(call("PUT", "/api/account/" + zhang.id() + "/status", owner, Map.of("enabled", false)));
        var preview = data(call("GET", "/api/account/deletion-preview?ids=" + zhang.id(), owner, null));
        data(call("DELETE", "/api/account/" + zhang.id(), owner,
                Map.of("confirmationToken", preview.path("confirmationToken").asString())));
        expectFiles(colleague, four.path("id").asString(), three, two, one);
        var retained = data(call("GET", "/api/file/get?id=" + one, colleague.token(), null));
        assertThat(retained.path("createBy").asString()).isEqualTo(zhang.id());
        assertThat(retained.toString()).doesNotContain("creatorId", "creatorName", "creator_id", "creator_name");
        // Deleting the uploader must not erase or rename the original creator on the file or its content.
        try (var db = faultConnection(); var query = db.prepareStatement("""
                SELECT bool_and(f.creator_id=? AND f.creator_name='zhang-san'
                    AND (f.creator_id,f.creator_name) IS NOT DISTINCT FROM (o.creator_id,o.creator_name)
                    AND (f.creator_id,f.creator_name) IS NOT DISTINCT FROM (b.creator_id,b.creator_name))
                FROM freesia.sys_file f JOIN freesia.sys_file_object o ON o.id=f.object_id
                JOIN freesia.sys_file_content b ON b.object_id=o.id WHERE f.id=?
                """)) {
            query.setObject(1, UUID.fromString(zhang.id()));
            query.setObject(2, UUID.fromString(one));
            try (var result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getBoolean(1)).isTrue();
            }
        }
        assertThat(retained.path("organizationId").asString()).isEqualTo(a);
        assertThat(call("GET", retained.path("url").asString(), colleague.token(), null).body()).isEqualTo("same-content");
    }

    @Test void fileAccessAndUploadHistoryFollowIndependentGrantsAfterTransfer() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String from = organization(root, "HISTORY_FROM"), to = organization(root, "HISTORY_TO");
        String upload = role("HISTORY_UPLOAD", "SELF", "system:file:upload");
        String files = role("HISTORY_FILES", "ALL", "system:file:query");
        String logs = role("HISTORY_LOGS", "ORG", "system:log:operation:query");
        var uploader = account("history-uploader", from, upload);
        var originalTeam = account("history-original", from, files, logs);
        var newTeam = account("history-new", to, files, logs);
        use(createStorage("file history", 1, Map.of()));
        var response = upload(uploader.token(), "report.txt", "private contents".getBytes());
        String fileId = data(response).path("id").asString();
        String trace = response.headers().firstValue("X-Trace-Id").orElseThrow();
        String history = "/api/log/operation/list?traceId=" + trace;
        String file = "/api/file/get?id=" + fileId;

        data(call("PUT", "/api/account/" + uploader.id() + "/organization", owner, Map.of("organizationId", to)));
        assertThat(data(call("GET", file, newTeam.token(), null)).path("organizationId").asString()).isEqualTo(from);
        var events = data(call("GET", history, originalTeam.token(), null));
        assertThat(events.path("total").asInt()).isOne();
        var event = events.path("records").get(0);
        assertThat(event.path("actionName").asString()).isEqualTo("system:file:upload");
        assertThat(event.path("targetId").asString()).isEqualTo(fileId);
        assertThat(event.path("organizationId").asString()).isEqualTo(from);
        String detail = "/api/log/operation/" + event.path("id").asString();
        data(call("GET", detail, originalTeam.token(), null));
        var hidden = data(call("GET", history, newTeam.token(), null));
        assertThat(hidden.path("records")).isEqualTo(events.path("records"));
        data(call("GET", detail, newTeam.token(), null));

        data(call("PUT", "/api/role/" + logs + "/status", owner, Map.of("enabled", false)));
        assertThat(call("GET", history, originalTeam.token(), null).statusCode()).isEqualTo(403);
        assertThat(call("GET", detail, originalTeam.token(), null).statusCode()).isEqualTo(403);
        assertThat(data(call("GET", file, originalTeam.token(), null)).path("id").asString()).isEqualTo(fileId);
    }

    private void expectFiles(User user, String... expected) throws Exception {
        var page = data(call("GET", "/api/file/page?name=same.txt", user.token(), null));
        assertThat(page.path("total").asInt()).isEqualTo(expected.length);
        var ids = new ArrayList<String>();
        page.path("records").forEach(item -> ids.add(item.path("id").asString()));
        assertThat(ids).containsExactly(expected);
    }
    @Test void fileFiltersAndVisibilityDoNotAskUsersToFixStorageSettings() throws Exception {
        for (var response : List.of(call("GET", "/api/file/page?sizeMinBytes=4&sizeMaxBytes=3", owner, null),
                call("GET", "/api/file/page?size=0", owner, null),
                call("PUT", "/api/file/visibility", owner, Map.of("id", UUID.randomUUID(), "visibility", "other")))) {
            error(response, 400, 13001);
            assertThat(json.readTree(response.body()).path("msg").asString()).isEqualTo("Please check the information you entered.");
        }
    }

    @Test void publicLinksAreRecheckedAndBatchDeletionReportsIndividualResults() throws Exception {
        for (int type : List.of(1, 10)) {
            use(createStorage("public-" + type, type, type == 1 ? Map.of() : Map.of("basePath", "visibility")));
            var file = data(upload(owner, "private.bin", "classified".getBytes()));
            String id = file.path("id").asString(), link = file.path("url").asString();
            data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "public")));
            var navigation = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + link))
                    .header("Sec-Fetch-Mode", "navigate").header("Sec-Fetch-Dest", "document").build();
            assertThat(http.send(navigation, HttpResponse.BodyHandlers.ofString()).body()).isEqualTo("classified");
            data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "private")));
            assertThat(call("GET", link, null, null).statusCode()).isEqualTo(401);
            var redirected = http.send(navigation, HttpResponse.BodyHandlers.ofString());
            assertThat(redirected.statusCode()).isEqualTo(302);
            assertThat(redirected.headers().firstValue("Location")).contains("/#/?download=" + id);
            assertThat(redirected.headers().firstValue("Cache-Control")).contains("private, no-store");
            assertThat(redirected.body()).isEmpty();
            var html = HttpRequest.newBuilder(navigation.uri()).header("Accept", "text/html,application/xhtml+xml").build();
            assertThat(http.send(html, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(302);
            var authorized = HttpRequest.newBuilder(navigation, (key, value) -> true).header("Authorization", owner).build();
            var bytes = http.send(authorized, HttpResponse.BodyHandlers.ofString());
            assertThat(bytes.body()).isEqualTo("classified");
            assertThat(bytes.headers().firstValue("Content-Disposition").orElseThrow()).contains("filename*=UTF-8''private.bin");
            var subresource = HttpRequest.newBuilder(navigation.uri())
                    .header("Sec-Fetch-Mode", "navigate").header("Sec-Fetch-Dest", "iframe").build();
            assertThat(http.send(subresource, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
            assertThat(call("GET", link, owner, null).body()).isEqualTo("classified");
            var viewer = account("private-viewer-" + type, null);
            assertThat(call("GET", link, viewer.token(), null).statusCode()).isEqualTo(403);
            data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "public")));
            assertThat(call("GET", link, null, null).body()).isEqualTo("classified");
            var batch = data(call("DELETE", "/api/file/delete-batch?ids=" + id + "&ids=" + UUID.randomUUID(), owner, null));
            assertThat(batch.get(0).path("deleted").asBoolean()).isTrue();
            assertThat(batch.get(1).path("deleted").asBoolean()).isFalse();
            error(call("GET", link, owner, null), 404, 13002);
        }
    }

    @Test void avatarUploadBindsOnlyTheAuthenticatedAccountAndNeverConfersFileAccess() throws Exception {
        String target = createStorage("photos", 10, Map.of("basePath", "profiles"));
        use(target);
        var member = account("avatar-member", null);
        var other = account("avatar-other", null);
        String endpoint = "/api/account/avatar";
        assertThat(data(call("GET", endpoint + "/available", member.token(), null)).asBoolean()).isTrue();
        var picture = picture(24, 24);
        var url = data(sendBytes(member.token(), endpoint, picture)).asString();
        assertThat(data(call("GET", "/api/account/detail", member.token(), null)).path("avatar").asString()).isEqualTo(url);
        assertThat(call("GET", url, member.token(), null).headers().firstValue("Content-Type")).contains("image/png");
        assertThat(call("GET", url, null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", url, other.token(), null).statusCode()).isEqualTo(403);
        assertThat(call("GET", url, owner, null).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/api/file/page", member.token(), null).statusCode()).isEqualTo(403);
        try {
            AuditFault.action = "account:avatar:save";
            error(sendBytes(member.token(), endpoint, picture), 503, 503);
            try (var files = Files.list(objects.resolve("profiles"))) { assertThat(files.count()).isEqualTo(1); }
            assertThat(data(call("GET", "/api/account/detail", member.token(), null)).path("avatar").asString()).isEqualTo(url);
        } finally { AuditFault.action = null; }
        assertThat(sendBytes(member.token(), endpoint + "?accountId=" + other.id(), picture).statusCode()).isEqualTo(400);
        var invalid = sendBytes(member.token(), endpoint, Arrays.copyOf(picture, 32));
        error(invalid, 400, 13001);
        assertThat(json.readTree(invalid.body()).path("msg").asString()).isEqualTo("无法使用该图片，请重新选择。");
        assertThat(data(call("GET", "/api/account/detail", other.token(), null)).path("avatar").isNull()).isTrue();
        data(call("PUT", "/api/file-config/update-enabled?id=" + target + "&enabled=0", owner, null));
        assertThat(data(call("GET", endpoint + "/available", member.token(), null)).asBoolean()).isFalse();
        error(sendBytes(member.token(), endpoint, picture), 503, 13004);
        assertThat(data(call("GET", "/api/account/detail", member.token(), null)).path("avatar").asString()).isEqualTo(url);
        var file = data(call("GET", "/api/file/page?name=avatar.png", owner, null)).path("records").get(0);
        assertThat(file.path("visibility").asString()).isEqualTo("private");
        assertThat(file.path("createBy").asString()).isEqualTo(member.id());
        assertThat(call("GET", file.path("url").asString(), member.token(), null).statusCode()).isEqualTo(403);
        data(call("DELETE", "/api/file/delete?id=" + file.path("id").asString(), owner, null));
        assertThat(call("GET", url, member.token(), null).statusCode()).isEqualTo(404);
        var missing = http.send(binary(owner, "/api/file/get?id=" + file.path("id").asString()).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        error(missing, 404, 13002);
        assertThat(json.readTree(missing.body()).path("msg").asString()).isEqualTo("找不到该文件，请刷新列表。");
    }

    private byte[] picture(int width, int height) throws Exception {
        var image = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var encoded = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", encoded);
        return encoded.toByteArray();
    }

    @Test void anIncompleteOrDamagedPngDoesNotReplaceTheCurrentAvatar() throws Exception {
        var target = createStorage("validated-avatars", 1, Map.of());
        use(target);
        var user = account("valid-png", null);
        String upload = "/api/account/avatar";
        var png = picture(30, 20);
        var initial = data(sendBytes(user.token(), upload, png)).asString();
        var badChecksum = png.clone();
        badChecksum[32] ^= 1;
        for (byte[] invalid : List.of(Arrays.copyOf(png, png.length - 12), badChecksum,
                Arrays.copyOf(png, png.length + 1), picture(2049, 1), "not a picture".getBytes())) {
            error(sendBytes(user.token(), upload, invalid), 400, 13001);
        }
        error(sendBytes(user.token(), upload, new byte[2 * 1024 * 1024]), 413, 413);
        assertThat(data(call("GET", "/api/account/info", user.token(), null)).path("avatar").asString()).isEqualTo(initial);
        data(call("DELETE", "/api/file/delete?id=" + initial.substring(initial.lastIndexOf('/') + 1), owner, null));
        data(call("PUT", "/api/file-config/update-enabled?id=" + target + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + target, owner, null));
    }

    @Test void avatarReplacementIsGlobalAndTheAccountAuditMustCommitWithTheBinding() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String team = organization(root, "EDIT_PHOTO"), outside = organization(root, "OTHER_PHOTO");
        String writer = role("PHOTO_EDIT", "ORG", "system:account:update", "system:account:query");
        String logs = role("PHOTO_TRACE", "SELF", "system:log:operation:query");
        var editor = account("photo-editor", team, writer, logs);
        var member = account("photo-recipient", team);
        var viewer = account("photo-viewer", team, role("PHOTO_VIEW", "ALL", "system:account:query"));
        use(createStorage("edited-photo", 1, Map.of()));
        byte[] image = picture(32, 32);
        String endpoint = "/api/account/" + member.id() + "/avatar";
        error(sendBytes(viewer.token(), endpoint, image), 403, 403);
        String path = data(sendBytes(editor.token(), endpoint, image)).asString();
        assertThat(path).startsWith("/api/account/avatar/" + member.id() + "/");
        assertThat(call("GET", path, member.token(), null).statusCode()).isEqualTo(200);
        assertThat(data(call("GET", "/api/account/" + member.id() + "/detail-card", editor.token(), null))
                .path("header").path("avatar").asString()).isEqualTo(path);
        assertThat(data(call("GET", "/api/account/detail", editor.token(), null)).path("avatar").isNull()).isTrue();
        String file = path.substring(path.lastIndexOf('/') + 1);
        var metadata = data(call("GET", "/api/file/get?id=" + file, owner, null));
        assertThat(metadata.path("createBy").asString()).isEqualTo(editor.id());
        try (var db = faultConnection(); var query = db.prepareStatement("""
                SELECT f.creator_id=? AND f.creator_name='photo-editor'
                    AND (f.creator_id,f.creator_name) IS NOT DISTINCT FROM (o.creator_id,o.creator_name)
                FROM freesia.sys_file f JOIN freesia.sys_file_object o ON o.id=f.object_id WHERE f.id=?
                """)) {
            query.setObject(1, UUID.fromString(editor.id()));
            query.setObject(2, UUID.fromString(file));
            try (var result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getBoolean(1)).isTrue();
            }
        }
        assertThat(metadata.path("visibility").asString()).isEqualTo("private");
        error(call("GET", "/api/file/download?id=" + file, member.token(), null), 403, 403);
        var audit = data(call("GET", "/api/log/operation/observations?targetId=" + member.id(), editor.token(), null));
        assertThat(audit.get(0).path("action").asString()).isEqualTo("system:account:update");
        assertThat(audit.get(0).path("success").asBoolean()).isTrue();
        try {
            AuditFault.action = "system:account:update";
            error(sendBytes(editor.token(), endpoint, image), 503, 503);
        } finally { AuditFault.action = null; }
        assertThat(data(call("GET", "/api/account/detail", member.token(), null)).path("avatar").asString()).isEqualTo(path);
        data(call("PUT", "/api/account/" + member.id() + "/organization", owner, Map.of("organizationId", outside)));
        assertThat(call("GET", path, editor.token(), null).statusCode()).isEqualTo(200);
        data(sendBytes(editor.token(), endpoint, image));
        String own = data(sendBytes(member.token(), "/api/account/avatar", image)).asString();
        assertThat(call("GET", path, member.token(), null).statusCode()).isEqualTo(404);
        assertThat(call("GET", own, member.token(), null).statusCode()).isEqualTo(200);
    }

    @Test void revokingEditDuringAvatarTransferPreventsRegistrationAndAuditsEachRejection() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String team = organization(root, "PHOTO_BEFORE");
        var writer = role("PHOTO_LOCAL", "ORG", "system:account:update");
        var logs = role("PHOTO_AUDIT", "SELF", "system:log:operation:query");
        var editor = account("local-portrait-editor", team, writer, logs);
        var member = account("moving-portrait", team);
        use(createStorage("moving-photo", 10, Map.of("basePath", "moving-photo")));
        // Send enough data to flush the HTTP client's buffers before withholding the last byte.
        var image = new java.awt.image.BufferedImage(192, 192, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var random = new Random(14);
        image.setRGB(0, 0, 192, 192, random.ints(192 * 192).toArray(), 0, 192);
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", bytes);
        byte[] png = bytes.toByteArray();
        String endpoint = "/api/account/" + member.id() + "/avatar";
        try (var input = new java.io.PipedInputStream(png.length); var sender = new java.io.PipedOutputStream(input)) {
            sender.write(png, 0, png.length - 1);
            var request = binary(editor.token(), endpoint).POST(HttpRequest.BodyPublishers.ofInputStream(() -> input)).build();
            var uploading = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            awaitEntries(objects.resolve("moving-photo"), 1);
            data(call("PUT", "/api/role/" + writer + "/status", owner, Map.of("enabled", false)));
            sender.write(png[png.length - 1]);
            sender.close();
            error(uploading.get(10, TimeUnit.SECONDS), 403, 403);
        }
        error(sendBytes(editor.token(), endpoint, png), 403, 403);
        assertThat(hasContent(objects.resolve("moving-photo"))).isFalse();
        assertThat(data(call("GET", "/api/account/detail", member.token(), null)).path("avatar").isNull()).isTrue();
        var events = data(call("GET", "/api/log/operation/observations?targetId=" + member.id(), editor.token(), null));
        assertThat(events.size()).isEqualTo(2);
        for (var event : events) {
            assertThat(event.path("action").asString()).isEqualTo("system:account:update");
            assertThat(event.path("success").asBoolean()).isFalse();
            assertThat(event.path("outcomeCode").asString()).isEqualTo("FORBIDDEN");
        }
    }

    @Test void accountQueryReadsCurrentAvatarsAcrossOrganizationsButNotStaleBindings() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String a = organization(root, "PHOTO_A"), b = organization(root, "PHOTO_B");
        var viewer = account("avatar-query", a, role("PHOTO_ORG", "ORG", "system:account:query"));
        var member = account("avatar-colleague", a);
        use(createStorage("scoped-photo", 1, Map.of()));
        String old = data(sendBytes(member.token(), "/api/account/avatar", picture(30, 20))).asString();
        String current = data(sendBytes(member.token(), "/api/account/avatar", picture(20, 20))).asString();
        assertThat(current).isNotEqualTo(old);
        assertThat(call("GET", old, member.token(), null).statusCode()).isEqualTo(404);
        assertThat(call("GET", old, viewer.token(), null).statusCode()).isEqualTo(404);
        assertThat(call("GET", current, viewer.token(), null).statusCode()).isEqualTo(200);
        String fileId = current.substring(current.lastIndexOf('/') + 1);
        error(call("GET", "/api/file/download?id=" + fileId, viewer.token(), null), 403, 403);
        error(call("PUT", "/api/account/profile", viewer.token(), Map.of("avatar", current)), 400, 400);
        data(call("PUT", "/api/account/" + member.id() + "/organization", owner, Map.of("organizationId", b)));
        assertThat(call("GET", current, viewer.token(), null).statusCode()).isEqualTo(200);
        assertThat(call("GET", current, member.token(), null).statusCode()).isEqualTo(200);
        var original = data(call("GET", "/api/file/get?id=" + fileId, owner, null));
        assertThat(original.path("organizationId").asString()).isEqualTo(a);
    }

    @Test void leafOrganizationDoesNotRestrictGlobalFileActions() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String org = role("FILE_EMPTY_ORG", "SUB_ORG", "system:file:query", "system:file:upload");
        var viewer = account("leaf-file-org", organization(root, "LEAF"), org);
        use(createStorage("leaf uploads", 1, Map.of()));
        var file = data(upload(viewer.token(), "leaf.txt", new byte[] {1}));
        assertThat(data(call("GET", "/api/file/page?name=leaf.txt", viewer.token(), null)).toString()).contains(file.path("id").asString());
        assertThat(data(call("GET", "/api/file/types", viewer.token(), null)).size()).isPositive();
    }

    @Test void changingOrganizationAndDirectoryDuringTransferUsesRegistrationOwnerAndOriginalLocation() throws Exception {
        String root = data(call("GET", "/api/organization/tree", owner, null)).get(0).path("id").asString();
        String from = organization(root, "MOVE_START"), to = organization(root, "MOVE_END");
        var org = role("MOVING_UPLOAD", "ORG", "system:file:upload", "system:file:download", "system:file:query");
        var member = account("during-move", from, org);
        var origin = account("original-org", from, org);
        String target = createStorage("moving", 10, Map.of("basePath", "start"));
        use(target);
        var old = data(upload(member.token(), "previous.txt", "first".getBytes()));
        try (var upload = partialUpload(port, "moving.txt", member.token(), 32769, 32768)) {
            awaitEntries(objects.resolve("start"), 2);
            data(call("PUT", "/api/account/" + member.id() + "/organization", owner, Map.of("organizationId", to)));
            data(call("PUT", "/api/file-config/update", owner, Map.of("id", target, "name", "moving", "storage", 10,
                    "config", json.writeValueAsString(Map.of("basePath", "end")))));
            assertThat(upload.finish()).startsWith("HTTP/1.1 200");
        }
        var result = data(call("GET", "/api/file/page?name=moving.txt", member.token(), null)).path("records").get(0);
        assertThat(result.path("organizationId").asString()).isEqualTo(to);
        assertThat(call("GET", result.path("url").asString(), member.token(), null).body()).hasSize(32769);
        assertThat(call("GET", old.path("url").asString(), origin.token(), null).body()).isEqualTo("first");
        assertThat(call("GET", result.path("url").asString(), origin.token(), null).body()).hasSize(32769);
        assertThat(Files.exists(objects.resolve("end"))).isFalse();
        data(upload(member.token(), "later.txt", "later".getBytes()));
        assertThat(hasContent(objects.resolve("end"))).isTrue();
    }

    @Test void aTruncatedObjectFailsBeforeReturningSuccessfulDownloadHeaders() throws Exception {
        use(createStorage("short-local-read", 10, Map.of("basePath", "short-read")));
        var local = data(upload(owner, "lost-local.bin", new byte[70000]));
        try (var paths = Files.list(objects.resolve("short-read"))) {
            Files.write(paths.findFirst().orElseThrow(), new byte[] {1});
        }
        error(call("GET", local.path("url").asString(), owner, null), 502, 13006);
        use(createStorage("short-pg-read", 1, Map.of()));
        var pg = data(upload(owner, "lost-pg.bin", new byte[600 * 1024]));
        // Simulate loss of a middle block after successful registration. Observe only through HTTP.
        try (var db = faultConnection();
             var sql = db.prepareStatement("""
                     DELETE FROM freesia.sys_file_content WHERE chunk_no=1
                     AND object_id=(SELECT object_id FROM freesia.sys_file WHERE id=?)
                     """)) {
            sql.setObject(1, UUID.fromString(pg.path("id").asString()));
            sql.executeUpdate();
        }
        error(call("GET", pg.path("url").asString(), owner, null), 502, 13006);
    }

    @Test void aShortMiddleChunkAndLongerLastChunkCannotStartAPartialDownload() throws Exception {
        use(createStorage("misaligned-pg", 1, Map.of()));
        var file = data(upload(owner, "misaligned.bin", new byte[600 * 1024]));
        // Preserve the aggregate size and row count but damage the shape after registration.
        try (var db = faultConnection();
             var sql = db.prepareStatement("""
                     UPDATE freesia.sys_file_content SET content=CASE chunk_no
                         WHEN 1 THEN substr(content, 2) ELSE content || 'x'::bytea END
                     WHERE chunk_no IN (1,2) AND object_id=(SELECT object_id FROM freesia.sys_file WHERE id=?)
                     """)) {
            sql.setObject(1, UUID.fromString(file.path("id").asString()));
            sql.executeUpdate();
        }
        error(call("GET", file.path("url").asString(), owner, null), 502, 13006);
    }

    @Test void aProbeChecksTheReadBackBytesAndDistinguishesAnAdditionalCleanupFailure() throws Exception {
        String target = createStorage("wrong-readback", 1, Map.of());
        String probe = "/api/file-config/test?id=" + target;
        var before = data(call("GET", "/api/file/page", owner, null)).path("total");
        // Acknowledge the original write, but return different bytes of exactly the same length.
        try (var db = faultConnection();
             var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.change_readback() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        UPDATE freesia.sys_file_content SET content=set_byte(content,0,255)
                          WHERE object_id=NEW.object_id AND chunk_no=NEW.chunk_no;
                        RETURN NEW;
                    END $$;
                    CREATE TRIGGER change_readback AFTER INSERT ON freesia.sys_file_content
                    FOR EACH ROW EXECUTE FUNCTION freesia.change_readback()
                    """);
            try {
                error(call("POST", probe, owner, null), 502, 13006);
                sql.execute("""
                        CREATE FUNCTION freesia.fail_cleanup() RETURNS trigger LANGUAGE plpgsql AS $$
                        BEGIN RAISE EXCEPTION 'internal test storage error'; END $$;
                        CREATE TRIGGER fail_cleanup BEFORE DELETE ON freesia.sys_file_content
                        FOR EACH ROW EXECUTE FUNCTION freesia.fail_cleanup()
                        """);
                var result = call("POST", probe, owner, null);
                error(result, 502, 13011);
                assertThat(result.body()).containsIgnoringCase("read").contains("Check the storage folder.")
                        .contains("The test file may still be there.").doesNotContain("internal test storage error");
            } finally {
                sql.execute("""
                        DROP TRIGGER change_readback ON freesia.sys_file_content; DROP FUNCTION freesia.change_readback();
                        DROP TRIGGER IF EXISTS fail_cleanup ON freesia.sys_file_content; DROP FUNCTION IF EXISTS freesia.fail_cleanup()
                        """);
            }
        }
        assertThat(data(call("GET", "/api/file/page", owner, null)).path("total")).isEqualTo(before);
        data(call("PUT", "/api/file-config/update-enabled?id=" + target + "&enabled=0", owner, null));
        assertThat(reconcile(target, true)).contains("cleaned=1", "failed=0");
        data(call("DELETE", "/api/file-config/delete?id=" + target, owner, null));
    }

    @Test void aProbeThatCannotRemoveItsDatabaseContentMustNotReportSuccess() throws Exception {
        String target = createStorage("probe-failure", 1, Map.of());
        String local = createStorage("probe-default", 10, Map.of("basePath", "probe-default"));
        use(local);
        var before = data(call("GET", "/api/file/page", owner, null)).path("total");
        String probe = "/api/file-config/test?id=" + target;
        // The database acknowledges the statement but refuses to remove the content.
        try (var db = faultConnection();
             var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.keep_chunk() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RETURN NULL; END $$;
                    CREATE TRIGGER keep_chunk BEFORE DELETE ON freesia.sys_file_content
                    FOR EACH ROW EXECUTE FUNCTION freesia.keep_chunk()
                    """);
            try {
                var result = call("POST", probe, owner, null);
                error(result, 502, 13007);
                assertThat(result.body()).contains("Check the storage folder.").contains("The test file may still be there.");
            } finally {
                sql.execute("DROP TRIGGER keep_chunk ON freesia.sys_file_content; DROP FUNCTION freesia.keep_chunk()");
            }
        }
        assertThat(data(call("GET", "/api/file/page", owner, null)).path("total")).isEqualTo(before);
        assertThat(data(upload(owner, "after-probe.txt", new byte[] {1})).path("configId").asString()).isEqualTo(local);
        error(call("DELETE", "/api/file-config/delete?id=" + target, owner, null), 409, 13003);
        data(call("PUT", "/api/file-config/update-enabled?id=" + target + "&enabled=0", owner, null));
        assertThat(reconcile(target, true)).contains("cleaned=1", "failed=0");
        data(call("DELETE", "/api/file-config/delete?id=" + target, owner, null));
    }

    @Test void aShortDatabaseChunkCannotBeRegisteredEvenWhenTheWriteAcknowledgesSuccess() throws Exception {
        String id = createStorage("short-database-write", 1, Map.of());
        use(id);
        // Fault confined to this test container. All outcome checks use public HTTP.
        try (var db = faultConnection();
             var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.shorten_content() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN NEW.content = 'x'::bytea; RETURN NEW; END $$;
                    CREATE TRIGGER short_write BEFORE INSERT ON freesia.sys_file_content
                    FOR EACH ROW WHEN (NEW.chunk_no=1) EXECUTE FUNCTION freesia.shorten_content()
                    """);
            try {
                error(upload(owner, "incomplete.bin", new byte[600 * 1024]), 502, 13005);
                assertThat(data(call("GET", "/api/file/page?name=incomplete.bin", owner, null)).path("total").asInt()).isZero();
            } finally {
                sql.execute("DROP TRIGGER short_write ON freesia.sys_file_content; DROP FUNCTION freesia.shorten_content()");
            }
        }
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void anUnconfirmedRegistrationCannotPublishDatabaseChunksOrReplaceAnAvatar() throws Exception {
        String id = createStorage("registration-failure", 1, Map.of());
        use(id);
        var account = account("registration-failure", null);
        String avatar = "/api/account/avatar";
        String old = data(sendBytes(account.token(), avatar, picture(16, 16))).asString();
        var before = data(call("GET", "/api/file/page", owner, null)).path("total");
        try (var db = faultConnection(); var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.skip_registration() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RETURN NULL; END $$;
                    CREATE TRIGGER skip_registration BEFORE INSERT ON freesia.sys_file
                    FOR EACH ROW EXECUTE FUNCTION freesia.skip_registration()
                    """);
            try {
                error(upload(owner, "register-failure.bin", new byte[512 * 1024]), 503, 503);
                error(sendBytes(account.token(), avatar, picture(20, 20)), 503, 503);
            } finally {
                sql.execute("DROP TRIGGER skip_registration ON freesia.sys_file; DROP FUNCTION freesia.skip_registration()");
            }
        }
        assertThat(data(call("GET", "/api/file/page", owner, null)).path("total")).isEqualTo(before);
        assertThat(data(call("GET", "/api/account/detail", account.token(), null)).path("avatar").asString()).isEqualTo(old);
        assertThat(call("GET", old, account.token(), null).statusCode()).isEqualTo(200);
        data(call("DELETE", "/api/file/delete?id=" + old.substring(old.lastIndexOf('/') + 1), owner, null));
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void losingAnEarlierCommittedChunkPreventsRegistrationOfTheWholeFile() throws Exception {
        String id = createStorage("missing-during-write", 1, Map.of());
        use(id);
        // Between commits, a previously acknowledged block is lost. Later writes still succeed.
        try (var db = faultConnection();
             var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.lose_first_chunk() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        DELETE FROM freesia.sys_file_content WHERE object_id=NEW.object_id AND chunk_no=0;
                        RETURN NEW;
                    END $$;
                    CREATE TRIGGER lose_first AFTER INSERT ON freesia.sys_file_content
                    FOR EACH ROW WHEN (NEW.chunk_no=1) EXECUTE FUNCTION freesia.lose_first_chunk()
                    """);
            try {
                error(upload(owner, "missing-during-write.bin", new byte[600 * 1024]), 502, 13005);
            } finally {
                sql.execute("DROP TRIGGER lose_first ON freesia.sys_file_content; DROP FUNCTION freesia.lose_first_chunk()");
            }
        }
        assertThat(data(call("GET", "/api/file/page?name=missing-during-write.bin", owner, null)).path("total").asInt()).isZero();
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void aSecondInstanceUsesSavedChangesOnItsNextWriteWithoutMovingAnInFlightUpload() throws Exception {
        String local = createStorage("shared-local", 10, Map.of("basePath", "shared-before"));
        String database = createStorage("shared-db", 1, Map.of());
        use(local);
        try (var peer = secondServer();
             var first = partialUpload(peer.port(), "shared-early.bin", owner, 32769, 32768)) {
            awaitEntries(objects.resolve("shared-before"), 1);
            data(call("PUT", "/api/file-config/update", owner, Map.of("id", local, "storage", 10,
                    "name", "shared-local", "config", "{\"basePath\":\"shared-after\"}")));
            try (var next = partialUpload(peer.port(), "shared-later.bin", owner, 32769, 32768)) {
                awaitEntries(objects.resolve("shared-after"), 1);
                use(database);
                assertThat(next.finish()).startsWith("HTTP/1.1 200");
            }
            data(call("PUT", "/api/file-config/update-enabled?id=" + local + "&enabled=0", owner, null));
            try (var last = partialDatabaseUpload(peer.port(), "shared-db.bin")) {
                assertThat(last.finish()).startsWith("HTTP/1.1 200");
            }
            assertThat(first.finish()).startsWith("HTTP/1.1 200");
            var files = data(call("GET", "/api/file/page?name=shared-", owner, null));
            assertThat(files.path("total").asInt()).isEqualTo(3);
            for (var file : files.path("records")) {
                boolean pg = file.path("name").asString().equals("shared-db.bin");
                assertThat(file.path("configId").asString()).isEqualTo(pg ? database : local);
                assertThat(call("GET", file.path("url").asString(), owner, null).body()).hasSize(pg ? 1048576 : 32769);
            }
            data(call("PUT", "/api/file-config/update-enabled?id=" + database + "&enabled=0", owner, null));
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + peer.port() + "/api/file/upload?name=no-target.bin"))
                    .header("Authorization", owner).header("Content-Type", "application/octet-stream")
                    .timeout(Duration.ofSeconds(10)).POST(HttpRequest.BodyPublishers.ofByteArray(new byte[] {1})).build();
            error(http.send(request, HttpResponse.BodyHandlers.ofString()), 503, 13004);
        }
    }

    @Test void explicitRecoveryAfterWriterExitReleasesOnlyUnregisteredObjectsOnTheSelectedStorage() throws Exception {
        String local = createStorage("process-local", 10, Map.of("basePath", "process"));
        String database = createStorage("process-database", 1, Map.of());
        use(database);
        var interrupted = data(upload(owner, "remove.txt", "retry".getBytes()));
        String remove = "/api/file/delete?id=" + interrupted.path("id").asString();
        String detail = "/api/file/get?id=" + interrupted.path("id").asString();
        use(local);
        var keep = data(upload(owner, "keep.txt", "intact".getBytes()));
        Path folder = objects.resolve("process");
        try (var writer = secondServer();
             var first = partialUpload(writer.port(), "local-part.bin", owner, 1048576, 600 * 1024)) {
            awaitEntries(folder, 2);
            use(database);
            try (var second = partialDatabaseUpload(writer.port(), "pg-part.bin")) {
                data(call("PUT", "/api/file-config/update-enabled?id=" + database + "&enabled=0", owner, null));
                error(call("DELETE", "/api/file-config/delete?id=" + database, owner, null), 409, 13003);
                crashDuringDeletion(writer, remove, detail);
            }
        }
        assertThat(data(call("GET", "/api/file/page?name=-part.bin", owner, null)).path("total").asInt()).isZero();
        assertThat(entries(folder)).isEqualTo(2);
        assertThat(recoveryCommand(false, "--config-id=" + database)).contains("--confirm-writers-stopped");
        assertThat(reconcile(database, true)).contains("cleaned=1", "retryable=1", "failed=0");
        assertThat(data(call("GET", detail, owner, null)).path("state").asString()).isEqualTo("DELETE_FAILED");
        error(call("GET", interrupted.path("url").asString(), owner, null), 409, 13009);
        error(call("DELETE", "/api/file-config/delete?id=" + database, owner, null), 409, 13003);
        data(call("DELETE", remove, owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + database, owner, null));
        assertThat(entries(folder)).isEqualTo(2);
        // Recovery uses the original revision, not the newly selected subdirectory.
        data(call("PUT", "/api/file-config/update", owner, Map.of("id", local, "name", "moved", "storage", 10,
                "config", "{\"basePath\":\"different\"}")));
        assertThat(reconcile(local, false)).contains("Disable the target");
        assertThat(entries(folder)).isEqualTo(2);
        data(call("PUT", "/api/file-config/update-enabled?id=" + local + "&enabled=0", owner, null));
        Path offline = objects.resolve("offline-process");
        Files.move(folder, offline);
        try {
            assertThat(reconcile(local, false)).contains("cleaned=0", "failed=1").doesNotContain(folder.toString());
            assertThat(entries(offline)).isEqualTo(2);
        } finally { Files.move(offline, folder); }
        assertThat(reconcile(local, true)).contains("cleaned=1", "retryable=0", "failed=0");
        assertThat(entries(folder)).isEqualTo(1);
        assertThat(call("GET", keep.path("url").asString(), owner, null).body()).isEqualTo("intact");
        assertThat(reconcile(local, true)).contains("cleaned=0", "retryable=0");
    }

    @Test void interruptedDatabaseUploadNeverBecomesReadableAndReleasesItsLocation() throws Exception {
        String id = createStorage("interrupted-db", 1, Map.of());
        use(id);
        String path = "/api/file/page?name=aborted-db.bin";
        try (var upload = partialDatabaseUpload(port, "aborted-db.bin")) {
            // A second HTTP request can change the target while later chunks are still pending.
            data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
            assertThat(data(call("GET", path, owner, null)).path("total").asInt()).isZero();
            error(call("DELETE", "/api/file-config/delete?id=" + id, owner, null), 409, 13003);
            assertThat(upload.interrupt()).doesNotContain("HTTP/1.1 200");
        }
        assertThat(data(call("GET", path, owner, null)).path("total").asInt()).isZero();
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void aLocalObjectLostDuringTransferCannotBeRegisteredFromAnOpenStream() throws Exception {
        String id = createStorage("lost-during-write", 10, Map.of("basePath", "lost-during-write"));
        use(id);
        Path folder = objects.resolve("lost-during-write");
        try (var upload = partialUpload(port, "disappeared.bin", owner, 1048576, 600 * 1024)) {
            awaitEntries(folder, 1);
            // Removing the directory entry does not interrupt writes to an already open file on Unix.
            try (var paths = Files.list(folder)) { Files.delete(paths.findFirst().orElseThrow()); }
            assertThat(upload.finish()).startsWith("HTTP/1.1 502").contains("\"code\":13005").doesNotContain(folder.toString());
        }
        assertThat(data(call("GET", "/api/file/page?name=disappeared.bin", owner, null)).path("total").asInt()).isZero();
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void revokingTheUploadRoleDuringAHealthyTransferPreventsRegistration() throws Exception {
        var grant = role("REVOKE_IN_FLIGHT", "SELF", "system:file:upload");
        var member = account("revoked-in-flight", null, grant);
        String id = createStorage("revoke-in-flight", 10, Map.of("basePath", "revoke-in-flight"));
        use(id);
        try (var upload = partialUpload(port, "rejected.bin", member.token(), 32769, 32768)) {
            awaitEntries(objects.resolve("revoke-in-flight"), 1);
            data(call("PUT", "/api/role/" + grant + "/status", owner, Map.of("enabled", false)));
            assertThat(upload.finish()).startsWith("HTTP/1.1 403").contains("\"code\":403,");
        }
        assertThat(data(call("GET", "/api/file/page?name=rejected.bin", owner, null)).path("total").asInt()).isZero();
        assertThat(hasContent(objects.resolve("revoke-in-flight"))).isFalse();
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void revokedUploadWithOfflineCleanupLeavesAnAuditableObjectButNoUsableFile() throws Exception {
        var upload = role("TEMPORARY_UPLOAD", "SELF", "system:file:upload");
        var audit = role("READ_OWN_AUDIT", "SELF", "system:log:operation:query");
        var member = account("revoked-writer", null, upload, audit);
        String config = createStorage("revoked-writer", 10, Map.of("basePath", "revoked-writer"));
        use(config);
        Path folder = objects.resolve("revoked-writer"), offline = objects.resolve("revoked-offline");
        String object;
        try (var pending = partialUpload(port, "revoked.txt", member.token(), 1048576, 600 * 1024)) {
            awaitEntries(folder, 1);
            try (var paths = Files.list(folder)) {
                object = paths.findFirst().orElseThrow().getFileName().toString();
            }
            // A storage key is never a file id, even for an administrator.
            error(call("GET", "/api/file/get?id=" + object, owner, null), 404, 13002);
            error(call("GET", "/api/file/download?id=" + object, owner, null), 404, 13002);
            error(call("PUT", "/api/file/visibility", owner, Map.of("id", object, "visibility", "public")), 404, 13002);
            error(call("DELETE", "/api/file/delete?id=" + object, owner, null), 404, 13002);
            data(call("PUT", "/api/role/" + upload + "/status", owner, Map.of("enabled", false)));
            Files.move(folder, offline);
            try {
                assertThat(pending.finish()).startsWith("HTTP/1.1 502").contains("\"code\":13007").doesNotContain(folder.toString());
            } finally { Files.move(offline, folder); }
        }
        assertThat(data(call("GET", "/api/file/page?name=revoked.txt", owner, null)).path("total").asInt()).isZero();
        var observations = data(call("GET", "/api/log/operation/observations?targetId=" + object, member.token(), null));
        assertThat(observations.size()).isEqualTo(1);
        var failure = observations.get(0);
        assertThat(failure.path("success").asBoolean()).isFalse();
        assertThat(failure.path("targetType").asString()).isEqualTo("FILE_OBJECT");
        assertThat(failure.path("outcomeCode").asString()).isEqualTo("FILE_CLEANUP");
        data(call("PUT", "/api/file-config/update-enabled?id=" + config + "&enabled=0", owner, null));
        error(call("DELETE", "/api/file-config/delete?id=" + config, owner, null), 409, 13003);
        assertThat(reconcile(config, true)).contains("cleaned=1", "failed=0");
        assertThat(hasContent(folder)).isFalse();
        data(call("DELETE", "/api/file-config/delete?id=" + config, owner, null));
    }

    @Test void accessExpiringAfterTransferStartsMustNotAuthorizeBrowserReplay() throws Exception {
        use(createStorage("expiry", 10, Map.of("basePath", "expiry")));
        var role = role("EXPIRING_UPLOAD", "SELF", "system:file:upload");
        User member;
        // Only new sessions issued in this test container have a short access lifetime.
        try (var db = faultConnection();
             var sql = db.createStatement()) {
            sql.execute("UPDATE freesia.sys_access_control SET access_seconds=3 WHERE scope_key='global'");
            try { member = account("short-transfer", null, role); }
            finally { sql.execute("UPDATE freesia.sys_access_control SET access_seconds=DEFAULT WHERE scope_key='global'"); }
        }
        interruptUpload(member, "expiry", () -> {
            long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
            while (call("GET", "/api/account/info", member.token(), null).statusCode() == 200
                    && System.nanoTime() < deadline) Thread.sleep(150);
            // A *new* request gets the standard refresh signal; the transfer in progress must not.
            error(upload(member.token(), "new.txt", new byte[] {1}), 401, 10002);
            return null;
        }, 401);
    }

    @Test void aLoggedOutUploadCannotFinishRegisteringEvenIfTheBodyWasAlreadyAccepted() throws Exception {
        String self = role("FILE_IN_FLIGHT", "SELF", "system:file:upload");
        var member = account("during-upload", null, self);
        use(createStorage("in-flight", 10, Map.of("basePath", "in-flight")));
        interruptUpload(member, "in-flight", () -> data(call("POST", "/api/auth/logout", member.token(), null)), 10003);
    }

    private void interruptUpload(User member, String folder, java.util.concurrent.Callable<?> interrupt,
                                 int expectedCode) throws Exception {
        var directory = objects.resolve(folder);
        try (var upload = partialUpload(port, "interrupted.txt", member.token(), 32769, 32768)) {
            // The private target has begun receiving bytes, but there is no readable metadata yet.
            awaitEntries(directory, 1);
            assertThat(data(call("GET", "/api/file/page?name=interrupted.txt", owner, null)).path("total").asInt()).isZero();
            interrupt.call();
            assertThat(upload.finish()).startsWith("HTTP/1.1 401").contains("\"code\":" + expectedCode + ",");
            assertThat(hasContent(directory)).isFalse();
            assertThat(data(call("GET", "/api/file/page?name=interrupted.txt", owner, null)).path("total").asInt()).isZero();
        }
    }

    @Test void localPathsRejectTraversalAndAProbeReportsBothWriteAndCleanupFailure() throws Exception {
        for (String path : List.of("..", "good/../outside", "/tmp", "a\\b", "a//b", "C:/folder")) {
            error(call("POST", "/api/file-config/create", owner, Map.of("name", "outside", "storage", 10,
                    "config", json.writeValueAsString(Map.of("basePath", path)))), 400, 13001);
        }
        Path outside = Files.createDirectory(dir.resolve("private"));
        Files.createDirectories(objects);
        Files.createSymbolicLink(objects.resolve("link"), outside);
        String id = createStorage("linked", 10, Map.of("basePath", "link/child"));
        var result = call("POST", "/api/file-config/test?id=" + id, owner, null);
        error(result, 502, 13010);
        assertThat(result.body()).contains("Could not save the test file.").contains("Check the storage folder.").doesNotContain(outside.toString());
        assertThat(hasContent(outside)).isFalse();
        error(call("DELETE", "/api/file-config/delete?id=" + id, owner, null), 409, 13003);
    }

    @Test void actualByteLimitAppliesToChunkedBodiesAndCompensationReleasesEveryReference() throws Exception {
        byte[] content = new byte[2 * 1024 * 1024 + 1];
        for (int type : List.of(1, 10)) {
            String id = createStorage("bounded-" + type, type, type == 1 ? Map.of() : Map.of("basePath", "bounded"));
            use(id);
            error(upload(owner, "limit.bin", content), 413, 413);
            var request = binary(owner, "/api/file/upload?name=limit.bin")
                    .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(content))).build();
            error(http.send(request, HttpResponse.BodyHandlers.ofString()), 413, 413);
            assertThat(data(call("GET", "/api/file/page?name=limit.bin", owner, null)).path("total").asLong()).isZero();
            assertThat(hasContent(objects.resolve("bounded"))).isFalse();
            data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
            data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
        }
    }

    @Test void aMissingObjectReservationMustPreventAnyExternalWrite() throws Exception {
        String id = createStorage("reservation", 10, Map.of("basePath", "reservation"));
        use(id);
        try (var db = faultConnection(); var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.skip_object() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RETURN NULL; END $$;
                    CREATE TRIGGER skip_object BEFORE INSERT ON freesia.sys_file_object
                    FOR EACH ROW EXECUTE FUNCTION freesia.skip_object()
                    """);
            try {
                var rejected = upload(owner, "untracked.bin", new byte[] {1});
                assertThat(hasContent(objects.resolve("reservation"))).isFalse();
                error(rejected, 503, 503);
                error(call("POST", "/api/file-config/test?id=" + id, owner, null), 503, 503);
                assertThat(hasContent(objects.resolve("reservation"))).isFalse();
            } finally {
                sql.execute("DROP TRIGGER skip_object ON freesia.sys_file_object; DROP FUNCTION freesia.skip_object()");
            }
        }
        assertThat(data(call("GET", "/api/file/page?name=untracked.bin", owner, null)).path("total").asInt()).isZero();
        data(call("PUT", "/api/file-config/update-enabled?id=" + id + "&enabled=0", owner, null));
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void aMissingLocationRevisionCannotSilentlyDisconnectTheCurrentDefault() throws Exception {
        String target = createStorage("revision-original", 10, Map.of("basePath", "original"));
        use(target);
        try (var db = faultConnection(); var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.skip_revision() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RETURN NULL; END $$;
                    CREATE TRIGGER skip_revision BEFORE INSERT ON freesia.sys_file_config_revision
                    FOR EACH ROW EXECUTE FUNCTION freesia.skip_revision()
                    """);
            try {
                error(call("PUT", "/api/file-config/update", owner, Map.of("id", target, "name", "revision-changed",
                        "storage", 10, "config", "{\"basePath\":\"new-folder\"}")), 503, 503);
                error(call("POST", "/api/file-config/create", owner,
                        Map.of("name", "revision-new", "storage", 1, "config", "{}")), 503, 503);
            } finally {
                sql.execute("DROP TRIGGER skip_revision ON freesia.sys_file_config_revision; DROP FUNCTION freesia.skip_revision()");
            }
        }
        var current = data(call("GET", "/api/file-config/get?id=" + target, owner, null));
        assertThat(current.path("name").asString()).isEqualTo("revision-original");
        assertThat(current.path("master").asBoolean()).isTrue();
        assertThat(current.path("config").path("basePath").asString()).isEqualTo("original");
        assertThat(data(upload(owner, "old-target.txt", new byte[] {1})).path("configId").asString()).isEqualTo(target);
    }

    @Test void editingTheDefaultCannotSilentlyRedirectNewWritesToABlockedDirectory() throws Exception {
        String id = createStorage("active-location", 10, Map.of("basePath", "active-location"));
        use(id);
        Files.writeString(Files.createDirectories(objects).resolve("invalid-location"), "not a directory");
        error(call("PUT", "/api/file-config/update", owner, Map.of("id", id, "name", "blocked", "storage", 10,
                "config", "{\"basePath\":\"invalid-location/new\"}")), 503, 13004);
        var current = data(call("GET", "/api/file-config/get?id=" + id, owner, null));
        assertThat(current.path("name").asString()).isEqualTo("active-location");
        assertThat(current.path("master").asBoolean()).isTrue();
        assertThat(current.path("config").path("basePath").asString()).isEqualTo("active-location");
        data(upload(owner, "location.txt", "still working".getBytes()));
        assertThat(hasContent(objects.resolve("active-location"))).isTrue();
    }

    @Test void anUnusableLocalDirectoryCannotReplaceTheDefaultOrOfferAvatarUploads() throws Exception {
        String database = createStorage("working-default", 1, Map.of());
        use(database);
        Path blocker = Files.createDirectories(objects).resolve("obstructed");
        Files.writeString(blocker, "not a directory");
        String local = createStorage("candidate", 10, Map.of("basePath", "obstructed/photos"));
        String makeDefault = "/api/file-config/update-master?id=" + local;
        String available = "/api/account/avatar/available";
        error(call("PUT", makeDefault, owner, null), 503, 13004);
        assertThat(data(upload(owner, "retained.bin", new byte[] {1})).path("configId").asString()).isEqualTo(database);
        assertThat(data(call("GET", available, owner, null)).asBoolean()).isTrue();
        Files.delete(blocker);
        use(local);
        assertThat(Files.notExists(blocker)).isTrue(); // Selecting a target is not a test write.
        Files.writeString(blocker, "offline again");
        assertThat(data(call("GET", available, owner, null)).asBoolean()).isFalse();
        error(sendBytes(owner, "/api/account/avatar", picture(16, 16)), 503, 13004);
        error(upload(owner, "unavailable.bin", new byte[] {2}), 503, 13004);
        assertThat(Files.readString(blocker)).isEqualTo("offline again");
        Files.delete(blocker);
        assertThat(data(call("GET", available, owner, null)).asBoolean()).isTrue();
        var file = data(upload(owner, "restored.bin", new byte[] {3}));
        assertThat(file.path("configId").asString()).isEqualTo(local);
        data(call("DELETE", "/api/file/delete?id=" + file.path("id").asString(), owner, null));
        use(database);
        data(call("DELETE", "/api/file-config/delete?id=" + local, owner, null));
    }

    @Test void concurrentMasterChangesNeverExposeTwoDefaultsAndDisabledTargetsCannotDisplaceTheWinner() throws Exception {
        var local = createStorage("switch-local", 10, Map.of("basePath", "switch"));
        var db = createStorage("switch-db", 1, Map.of());
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = tasks.submit(() -> { start.await(); use(local); return true; });
            var second = tasks.submit(() -> { start.await(); use(db); return true; });
            start.countDown();
            assertThat(first.get()).isTrue();
            assertThat(second.get()).isTrue();
        }
        var options = data(call("GET", "/api/file-config/page?name=switch-", owner, null)).path("records");
        var masters = new ArrayList<String>();
        for (var config : options) if (config.path("master").asBoolean()) masters.add(config.path("id").asString());
        assertThat(masters).hasSize(1);
        String other = masters.contains(db) ? local : db;
        data(call("PUT", "/api/file-config/update-enabled?id=" + other + "&enabled=0", owner, null));
        error(call("PUT", "/api/file-config/update-master?id=" + other, owner, null), 503, 13004);
        assertThat(data(upload(owner, "winner.bin", new byte[] {42})).path("configId").asString()).isEqualTo(masters.getFirst());
    }

    @Import(OperationAuditProbe.Configuration.class)
    @TestConfiguration
    static class AuditFault implements OperationAuditProbe {
        static volatile String action;
        static volatile String pausedTarget;
        static final CountDownLatch reserved = new CountDownLatch(1);
        static final CountDownLatch resume = new CountDownLatch(1);

        @Override public void beforeOperation(OperationAudit event) throws InterruptedException {
            if (event.success() && event.action().equals("system:file:delete") && event.targetId().equals(pausedTarget)) {
                reserved.countDown();
                if (!resume.await(12, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out waiting for logout");
            }
            if (event.success() && event.action().equals(action)) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    @Test void logoutDuringBatchStopsTheRemainingDeletesWithoutReplayingTheFirst() throws Exception {
        use(createStorage("batch logout", 1, Map.of()));
        String self = role("BATCH_LOGOUT", "SELF", "system:file:upload", "system:file:delete", "system:log:operation:query");
        String password = UUID.randomUUID().toString();
        var member = createAccount("batch-logout", password, null, self);
        String first = data(upload(member.token(), "first-item.bin", new byte[] {1})).path("id").asString();
        String second = data(upload(member.token(), "second-item.bin", new byte[] {2})).path("id").asString();
        String path = "/api/file/delete-batch?ids=" + first + "," + second;
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            AuditFault.pausedTarget = first;
            var pending = tasks.submit(() -> call("DELETE", path, member.token(), null));
            try {
                assertThat(AuditFault.reserved.await(8, TimeUnit.SECONDS)).isTrue();
                data(call("POST", "/api/auth/logout", member.token(), null));
            } finally {
                AuditFault.resume.countDown();
                AuditFault.pausedTarget = null;
            }
            var results = data(pending.get());
            assertThat(results.get(0).path("deleted").asBoolean()).isTrue();
            assertThat(results.get(1).path("deleted").asBoolean()).isFalse();
            assertThat(results.get(1).path("code").asInt()).isEqualTo(10003);
        }
        error(call("GET", "/api/file/get?id=" + first, owner, null), 404, 13002);
        data(call("GET", "/api/file/get?id=" + second, owner, null));
        // The observation endpoint exposes only the caller's own audit entries.
        String nextLogin = data(call("POST", "/api/auth/login", null,
                Map.of("userName", "batch-logout", "password", password))).path("token").asString();
        var audit = data(call("GET", "/api/log/operation/observations?targetId=" + second, nextLogin, null)).get(0);
        assertThat(audit.path("action").asString()).isEqualTo("system:file:delete");
        assertThat(audit.path("success").asBoolean()).isFalse();
    }

    @Test void physicalRemovalFailureRevokesPublicReadsAndCanBeRetriedAfterTheVolumeReturns() throws Exception {
        String config = createStorage("removable", 10, Map.of("basePath", "removable"));
        use(config);
        var file = data(upload(owner, "offline.txt", "not public after delete".getBytes()));
        String id = file.path("id").asString(), link = file.path("url").asString();
        data(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "public")));
        assertThat(call("GET", link, null, null).statusCode()).isEqualTo(200);
        Path volume = objects.resolve("removable"), offline = objects.resolve("offline");
        Files.move(volume, offline);
        try {
            error(call("DELETE", "/api/file/delete?id=" + id, owner, null), 502, 13007);
            var stalled = data(call("GET", "/api/file/get?id=" + id, owner, null));
            assertThat(stalled.path("state").asString()).isEqualTo("DELETE_FAILED");
            assertThat(call("GET", link, null, null).statusCode()).isEqualTo(401);
            error(call("GET", link, owner, null), 409, 13009);
            var audit = data(call("GET", "/api/log/operation/observations?targetId=" + id, owner, null)).get(0);
            assertThat(audit.path("success").asBoolean()).isFalse();
            assertThat(audit.path("outcomeCode").asString()).isEqualTo("FILE_CLEANUP");
            assertThat(hasContent(offline)).isTrue();
        } finally { Files.move(offline, volume); }
        data(call("DELETE", "/api/file/delete?id=" + id, owner, null));
        assertThat(hasContent(volume)).isFalse();
        error(call("GET", "/api/file/get?id=" + id, owner, null), 404, 13002);
    }

    @Test void failedAuditRollsBackRegistrationAndLeavesExternalDeletionRetryable() throws Exception {
        String config = createStorage("rollback", 10, Map.of("basePath", "rollback"));
        use(config);
        var path = objects.resolve("rollback");
        try {
            AuditFault.action = "system:file-config:update";
            error(call("PUT", "/api/file-config/update", owner, Map.of("id", config, "name", "must not persist", "storage", 10)), 503, 503);
            assertThat(data(call("GET", "/api/file-config/get?id=" + config, owner, null)).path("name").asString()).isEqualTo("rollback");
            var audit = data(call("GET", "/api/log/operation/observations?targetId=" + config, owner, null)).get(0);
            assertThat(audit.path("action").asString()).isEqualTo(AuditFault.action);
            assertThat(audit.path("success").asBoolean()).isFalse();

            AuditFault.action = "system:file:upload";
            error(upload(owner, "rolled-back.txt", "not registered".getBytes()), 503, 503);
            assertThat(hasContent(path)).isFalse();
            assertThat(data(call("GET", "/api/file/page?name=rolled-back.txt", owner, null)).path("total").asLong()).isZero();

            AuditFault.action = "system:file:delete";
            var entry = data(upload(owner, "retry.txt", "retry".getBytes()));
            String id = entry.path("id").asString();
            String remove = "/api/file/delete?id=" + id;
            error(call("DELETE", remove, owner, null), 503, 503);
            assertThat(hasContent(path)).isFalse();
            assertThat(data(call("GET", "/api/file/get?id=" + id, owner, null)).path("state").asString()).isEqualTo("DELETE_FAILED");
            error(call("GET", entry.path("url").asString(), owner, null), 409, 13009);
            error(call("PUT", "/api/file/visibility", owner, Map.of("id", id, "visibility", "public")), 409, 13009);
            AuditFault.action = null;
            data(call("DELETE", remove, owner, null));
            error(call("GET", "/api/file/get?id=" + id, owner, null), 404, 13002);
        } finally { AuditFault.action = null; }
    }

    @Test void updateDistinguishesOmittedRemarkFromClearingAndRejectsNonTextDirectories() throws Exception {
        String config = data(call("POST", "/api/file-config/create", owner, Map.of("name", "settings", "storage", 10,
                "remark", "keep", "config", "{\"basePath\":\"unchanged\"}"))).asString();
        String path = "/api/file-config/get?id=" + config;
        Map<String, Object> edit = new HashMap<>(Map.of("id", config, "storage", 10, "name", "updated"));
        data(call("PUT", "/api/file-config/update", owner, edit));
        var saved = data(call("GET", path, owner, null));
        assertThat(saved.path("remark").asString()).isEqualTo("keep");
        assertThat(saved.path("config").path("basePath").asString()).isEqualTo("unchanged");
        edit.put("remark", null);
        data(call("PUT", "/api/file-config/update", owner, edit));
        assertThat(data(call("GET", path, owner, null)).path("remark").isNull()).isTrue();
        edit.put("config", "{\"basePath\":123}");
        error(call("PUT", "/api/file-config/update", owner, edit), 400, 13001);
        assertThat(data(call("GET", path, owner, null)).path("config").path("basePath").asString()).isEqualTo("unchanged");
    }

    @Test void unrecordedSuccessForOneTargetRollsBackTheWholeConfigurationBatch() throws Exception {
        String first = createStorage("batch-audit-1", 1, Map.of());
        String second = createStorage("batch-audit-2", 1, Map.of());
        // A suppressed INSERT reports zero rows instead of throwing. Never commit a partial audit trail.
        try (var db = faultConnection();
             var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.ignore_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RETURN NULL; END $$;
                    CREATE TRIGGER ignore_receipt BEFORE INSERT ON freesia.sys_operation_log
                    FOR EACH ROW WHEN (NEW.result=1 AND NEW.target_id='%s') EXECUTE FUNCTION freesia.ignore_receipt()
                    """.formatted(UUID.fromString(second)));
            try {
                error(call("DELETE", "/api/file-config/delete-batch?ids=" + first + "," + second, owner, null), 503, 503);
            } finally {
                sql.execute("DROP TRIGGER ignore_receipt ON freesia.sys_operation_log; DROP FUNCTION freesia.ignore_receipt()");
            }
        }
        for (String id : List.of(first, second)) {
            data(call("GET", "/api/file-config/get?id=" + id, owner, null));
            var events = data(call("GET", "/api/log/operation/observations?targetId=" + id, owner, null));
            assertThat(events.get(0).path("action").asString()).isEqualTo("system:file-config:delete");
            assertThat(events.get(0).path("success").asBoolean()).isFalse();
            assertThat(events.get(0).path("outcomeCode").asString()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(events.get(1).path("action").asString()).isEqualTo("system:file-config:create");
        }
    }

    @Test void configurationBatchDeletionIsAtomicAndAuditedForEachDistinctTarget() throws Exception {
        String first = createStorage("batch-1", 10, Map.of("basePath", "batch"));
        String second = createStorage("batch-2", 1, Map.of());
        use(second);
        String batch = "/api/file-config/delete-batch?ids=" + first + "," + second + "," + first;
        error(call("DELETE", batch, owner, null), 409, 13003);
        for (String id : List.of(first, second)) {
            data(call("GET", "/api/file-config/get?id=" + id, owner, null));
            var event = data(call("GET", "/api/log/operation/observations?targetId=" + id, owner, null)).get(0);
            assertThat(event.path("action").asString()).isEqualTo("system:file-config:delete");
            assertThat(event.path("outcomeCode").asString()).isEqualTo("FILE_REFERENCED");
        }
        data(call("PUT", "/api/file-config/update-enabled?id=" + second + "&enabled=0", owner, null));
        try {
            AuditFault.action = "system:file-config:delete";
            error(call("DELETE", batch, owner, null), 503, 503);
        } finally { AuditFault.action = null; }
        for (String id : List.of(first, second)) data(call("GET", "/api/file-config/get?id=" + id, owner, null));
        data(call("DELETE", batch, owner, null));
        for (String id : List.of(first, second)) {
            error(call("GET", "/api/file-config/get?id=" + id, owner, null), 404, 13002);
            var events = data(call("GET", "/api/log/operation/observations?targetId=" + id, owner, null));
            assertThat(events.get(0).path("action").asString()).isEqualTo("system:file-config:delete");
            assertThat(events.get(0).path("success").asBoolean()).isTrue();
            assertThat(events.get(1).path("success").asBoolean()).isFalse();
            assertThat(events.get(1).path("outcomeCode").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        }
    }

    @Test void createCapabilityDoesNotExposeOtherConfigurationsOrBorrowTheirRights() throws Exception {
        String creator = role("STORAGE_CREATOR", "ALL", "system:file-config:create");
        var user = account("write-only-storage", null, creator);
        var types = data(call("GET", "/api/file-config/supported-storages", user.token(), null));
        var supported = new HashSet<Integer>();
        types.forEach(type -> supported.add(type.asInt()));
        assertThat(supported).containsExactlyInAnyOrder(1, 10, 11, 12, 20);
        var id = data(call("POST", "/api/file-config/create", user.token(), Map.of("name", "created", "storage", 1, "config", "{}"))).asString();
        error(call("GET", "/api/file-config/page", user.token(), null), 403, 403);
        error(call("GET", "/api/file-config/get?id=" + id, user.token(), null), 403, 403);
        error(call("PUT", "/api/file-config/update-master?id=" + id, user.token(), null), 403, 403);
        error(call("POST", "/api/file-config/test?id=" + id, user.token(), null), 403, 403);
        data(call("DELETE", "/api/file-config/delete?id=" + id, owner, null));
    }

    @Test void globalFileActionsWorkAcrossOwnersUntilRevoked() throws Exception {
        var list = role("LIST_FILES", "ALL", "system:file:query");
        var personal = role("PERSONAL_FILES", "SELF", "system:file:upload", "system:file:publish", "system:file:download", "system:file:delete");
        var user = account("independent-rights", null, list, personal);
        use(createStorage("separate rights", 1, Map.of()));
        var mine = data(upload(user.token(), "my.bin", new byte[] {1}));
        var theirs = data(upload(owner, "their.bin", new byte[] {2}));
        var mineId = mine.path("id").asString();
        var theirId = theirs.path("id").asString();
        data(call("GET", "/api/file/get?id=" + theirId, user.token(), null));
        assertThat(call("GET", theirs.path("url").asString(), user.token(), null).statusCode()).isEqualTo(200);
        data(call("PUT", "/api/file/visibility", user.token(), Map.of("id", theirId, "visibility", "public")));
        var result = data(call("DELETE", "/api/file/delete-batch?ids=" + theirId + "," + mineId, user.token(), null));
        assertThat(result.get(0).path("deleted").asBoolean()).isTrue();
        assertThat(result.get(1).path("deleted").asBoolean()).isTrue();
        var kept = data(upload(user.token(), "kept.bin", new byte[] {3}));
        data(call("PUT", "/api/role/" + personal + "/status", owner, Map.of("enabled", false)));
        error(call("GET", kept.path("url").asString(), user.token(), null), 403, 403);
        error(call("PUT", "/api/file/visibility", user.token(), Map.of("id", kept.path("id").asString(), "visibility", "public")), 403, 403);
        error(upload(user.token(), "kept.bin", new byte[] {4}), 403, 403);
        data(call("GET", "/api/file/get?id=" + kept.path("id").asString(), user.token(), null));
        assertThat(call("GET", kept.path("url").asString(), null, null).statusCode()).isEqualTo(401);
    }
}
