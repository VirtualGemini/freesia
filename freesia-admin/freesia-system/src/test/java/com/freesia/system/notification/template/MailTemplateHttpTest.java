package com.freesia.system.notification.template;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.OperationAuditProbe;
import com.freesia.system.TestInfrastructure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.concurrent.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.freesia.system.RoleHttpFixture.configuredRole;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MailTemplateHttpTest.AuditFault.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MailTemplateHttpTest extends TemplateHttpFixture {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @Override TestInfrastructure infrastructure() { return ENV; }
    @DynamicPropertySource static void configure(DynamicPropertyRegistry p) { ENV.register(p); }

    @Test void layerNamesStayWithTheEditableDefinitionAndNeverBecomeMailContent() throws Exception {
        var fields = new LinkedHashMap<String, Object>(Map.of("name", "Layers-" + UUID.randomUUID(),
                "sendType", "PASSWORD_CHANGED_NOTICE", "language", "en"));
        var id = data(command("POST", "/create", fields)).asString();
        String html = "<p>Notice</p><p>Details</p>";
        var names = List.of("", "Internal <label> 图层");
        data(command("PUT", "/update-content", Map.of("id", id, "content", html, "layerNames", names)));
        fields.put("id", id);
        data(command("PUT", "/update", fields));
        var saved = data(get("/get?id=" + id));
        assertThat(saved.path("layerNames").valueStream().map(JsonNode::asString).toList()).isEqualTo(names);
        assertThat(saved.path("content").asString()).isEqualTo(html);
        assertThat(data(get("/page?name=" + fields.get("name"))).path("records").path(0).has("layerNames")).isFalse();
        fields.remove("id");
        fields.put("copyFromId", id);
        fields.put("name", "Copy-" + UUID.randomUUID());
        var copy = data(command("POST", "/create", fields)).asString();
        assertThat(data(get("/get?id=" + copy)).path("layerNames")).isEqualTo(saved.path("layerNames"));
        error(command("PUT", "/update-content", Map.of("id", id, "content", "<p>Other</p>",
                "layerNames", List.of("x".repeat(121)))), 400, 12001);
        assertThat(data(get("/get?id=" + id))).isEqualTo(saved);
        data(command("PUT", "/update-content", Map.of("id", id, "content", "<p>Other</p>")));
        assertThat(data(get("/get?id=" + id)).has("layerNames")).isFalse();
    }

    @Test void builtinTimeFiltersIncludeBothBoundaries() throws Exception {
        var builtin = data(get("/builtin?sendType=LOGIN_CODE&language=en"));
        for (String field : List.of("createTime", "updateTime")) {
            var time = Instant.parse(builtin.path(field).asString());
            String page = "/page?templateType=SYSTEM&" + field;
            assertThat(data(get(page + "Start=" + time + "&" + field + "End=" + time)).path("total").asInt()).isEqualTo(18);
            assertThat(data(get(page + "Start=" + time.plusSeconds(1))).path("total").asInt()).isZero();
            assertThat(data(get(page + "End=" + time.minusSeconds(1))).path("total").asInt()).isZero();
        }
    }

    @Test void everyFixedPurposeHasTwoAddressableReadOnlyDefinitionsWithoutRealMailPolicy() throws Exception {
        Set<String> purposes = Set.of("LOGIN_CODE", "LOGIN_MFA_CODE", "PASSWORD_RESET_CODE", "BIND_EMAIL_CODE",
                "REBIND_EMAIL_CODE", "EMAIL_LOGIN_ENABLE_CODE", "SENSITIVE_OPERATION_CODE", "EMAIL_CHANGED_NOTICE", "PASSWORD_CHANGED_NOTICE");
        var metadata = data(get("/metadata"));
        assertThat(metadata.path("sendTypes").valueStream().map(JsonNode::asString).toList()).containsExactlyInAnyOrderElementsOf(purposes);
        assertThat(metadata.path("languages").valueStream().map(JsonNode::asString).toList()).containsExactly("zh", "en");
        assertThat(metadata.has("validityMinutes")).isFalse();
        assertThat(metadata.path("previewSample").propertyNames()).doesNotContain("fromAddress", "toAddress");
        var page = data(get("/page?templateType=SYSTEM&size=100"));
        assertThat(page.path("total").asInt()).isEqualTo(18);
        var installedAt = Instant.parse(page.path("records").path(0).path("createTime").asString());
        assertThat(installedAt).isBeforeOrEqualTo(Instant.now());
        for (var row : page.path("records")) {
            assertThat(Instant.parse(row.path("createTime").asString())).isEqualTo(installedAt);
            assertThat(Instant.parse(row.path("updateTime").asString())).isEqualTo(installedAt);
        }
        error(get("/builtin?sendType=REGISTER_CODE&language=en"), 400, 12006);
        var unsupported = get("/builtin?sendType=LOGIN_CODE&language=fr");
        error(unsupported, 400, 12006);
        assertThat(json.readTree(unsupported.body()).path("msg").asString())
                .isEqualTo("Choose the purpose and language (Simplified Chinese or English).");
        Set<String> ids = new HashSet<>();
        for (String purpose : purposes) for (String language : List.of("zh", "en")) {
            var builtin = data(get("/builtin?sendType=" + purpose + "&language=" + language));
            assertThat(builtin.path("language").asString()).isEqualTo(language);
            assertThat(builtin.path("type").asString()).isEqualTo(purpose);
            assertThat(builtin.path("templateType").asString()).isEqualTo("SYSTEM");
            assertThat(Instant.parse(builtin.path("createTime").asString())).isEqualTo(installedAt);
            assertThat(Instant.parse(builtin.path("updateTime").asString())).isEqualTo(installedAt);
            String id = builtin.path("id").asString();
            assertThat(ids.add(id)).isTrue();
            assertThat(data(get("/get?id=" + id))).isEqualTo(builtin);
            assertThat(builtin.path("subject").asString()).isNotBlank();
            String content = builtin.path("content").asString();
            assertThat(content).startsWith("<div style=\"font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#333333;line-height:1.6;\"><p style=\"margin:0;\">")
                    .contains("{{username}}").endsWith("</p></div>");
            String[] paragraphs = content.split("<br /><br />");
            if (purpose.endsWith("_CODE")) {
                assertThat(paragraphs).hasSize(5);
                assertThat(paragraphs[2]).contains("{{code}}");
                assertThat(paragraphs[3]).contains("{{validityMinutes}}");
            } else {
                assertThat(paragraphs).hasSize(3);
                assertThat(content).doesNotContain("{{code}}", "{{validityMinutes}}");
            }
        }
        for (var row : page.path("records")) assertThat(row.has("content")).isFalse();
        assertThat(get("/builtin?sendType=LOGIN_CODE&language=en-US").statusCode()).isEqualTo(400);
        assertThat(get("/builtin?sendType=NOTIFICATION&language=en").statusCode()).isEqualTo(400);
        assertThat(get("/builtin?sendType=LOGIN_CODE").statusCode()).isEqualTo(400);
    }

    @Test void previewUsesTextNodesAndRejectsInvalidTemplatesWithoutFetchingAnything() throws Exception {
        String language = "en";
        String body = "<p>&lt;script&gt;code sample&lt;/script&gt;<br>Code {{ code }} lasts {{validityMinutes}} minutes.</p>"
                + "<a href='http://example.invalid/guide'>Guide</a><img src='/local-image' width='60' alt='Map'>";
        var preview = data(command("POST", "/preview", Map.of("sendType", "LOGIN_CODE", "language", language, "subject", "A & B", "content", body)));
        assertThat(preview.path("subject").asString()).isEqualTo("A & B");
        assertThat(preview.path("html").asString()).contains("&lt;script&gt;", "/local-image").doesNotContain("{{");
        assertThat(preview.path("text").asString()).contains("<script>code sample</script>", "012345", "7 minutes", "Guide", "http://example.invalid/guide", "Map");
        for (String invalid : List.of("{{unknown}}", "{{{code}}}", "{{code}", "{{code.name}}", "{{code()}}", "{{\tcode}}", "}}")) {
            var response = command("POST", "/preview", Map.of("sendType", "LOGIN_CODE", "language", language, "subject", "Code", "content", body + invalid));
            assertThat(response.statusCode()).as(invalid).isEqualTo(400);
        }
        for (String invalid : List.of("<p hidden>{{code}}</p>", "<span style='display:none'>{{code}}</span>",
                "<span style='font-size:0'>{{code}}</span>", "<span style='color:#fff;background-color:white'>{{code}}</span>",
                "<a href='#'>{{code}}</a>", "<!--{{code}}-->", "<img alt='{{code}}'>", "<b style='color:{{code}}'>text</b>")) {
            assertThat(command("POST", "/preview", Map.of("sendType", "LOGIN_CODE", "language", language, "subject", "{{code}}", "content", invalid + "<p>{{validityMinutes}}</p>")).statusCode()).as(invalid).isEqualTo(400);
        }
        for (String invalid : List.of("<script>sample</script>", "<button>sample</button>", "<iframe></iframe>",
                "<a href='javascript:void(0)'>sample</a>", "<p onclick='sample'>text</p>", "<meta http-equiv='refresh' content='1'>")) {
            var response = command("POST", "/preview", Map.of("sendType", "LOGIN_CODE", "language", language, "subject", "OK", "content", invalid + body));
            assertThat(response.statusCode()).as(invalid).isEqualTo(400);
            assertThat(json.readTree(response.body()).path("code").asInt()).isEqualTo(12012);
        }
        assertThat(command("POST", "/preview", Map.of("sendType", "LOGIN_CODE", "language", language, "subject", "X\r\nY", "content", body)).statusCode()).isEqualTo(400);
    }

    @Test void onlyCustomDefinitionsCanChangeAndFailedOrIncompleteSavesLeaveBothSiblingsAlone() throws Exception {
        String builtin = data(get("/builtin?sendType=PASSWORD_RESET_CODE&language=en")).path("id").asString();
        var fields = new LinkedHashMap<String, Object>(Map.of("name", "Copy-" + UUID.randomUUID(), "language", "en", "sendType", "PASSWORD_RESET_CODE"));
        String copy = data(command("POST", "/create", fields)).asString();
        assertThat(UUID.fromString(copy).version()).isEqualTo(7);
        var original = data(get("/get?id=" + copy));
        assertThat(original.path("enabled").asInt()).isZero();
        assertThat(original.path("content")).isEqualTo(data(get("/get?id=" + builtin)).path("content"));
        for (String suffix : List.of("/delete?id=" + builtin, "/delete-batch?ids=" + copy + "&ids=" + builtin))
            error(command("DELETE", suffix, null), 403, 12007);
        error(command("PUT", "/update-enabled?id=" + builtin + "&enabled=0", null), 403, 12007);
        fields.put("id", builtin);
        error(command("PUT", "/update", fields), 403, 12007);
        error(command("POST", "/create", fields), 403, 12007);
        fields.remove("id"); fields.put("templateType", "SYSTEM");
        error(command("POST", "/create", fields), 403, 12007);
        fields.put("templateType", "CUSTOM"); fields.put("id", copy);
        fields.put("sendType", "LOGIN_CODE"); error(command("PUT", "/update", fields), 409, 12008);
        fields.put("sendType", "PASSWORD_RESET_CODE"); fields.put("language", "zh"); error(command("PUT", "/update", fields), 409, 12008);
        fields.put("language", "en"); fields.put("content", null); error(command("PUT", "/update", fields), 400, 12006);
        fields.put("content", ""); error(command("PUT", "/update", fields), 400, 12006);
        fields.put("content", "<p>{{code}} only</p>"); error(command("PUT", "/update", fields), 400, 12006);
        assertThat(data(get("/get?id=" + copy))).isEqualTo(original);
        data(command("DELETE", "/delete?id=" + copy, null));
        error(get("/get?id=" + copy), 404, 12002);
    }

    @Test void catalogTracksCommittedNamesButNeverPublishesARolledBackRevision() throws Exception {
        String path = "/api/settings/brand";
        int revision = data(call("GET", path, token, null)).path("revision").asInt();
        var changes = Map.of("revision", revision, "fields", Map.of("product", "花", "productEn", "Flower"),
                "images", Map.of());
        assertCatalogNames("Freesia", "Freesia");
        AuditFault.failBrand = true;
        try {
            assertThat(call("PUT", path, token, changes).statusCode()).isEqualTo(503);
        } finally {
            AuditFault.failBrand = false;
        }
        assertCatalogNames("Freesia", "Freesia");
        data(call("PUT", path, token, changes));
        try {
            assertCatalogNames("花", "Flower");
        } finally {
            data(call("PUT", path, token, Map.of("revision", revision + 1,
                    "fields", Map.of("product", "", "productEn", ""), "images", Map.of())));
        }
        assertCatalogNames("Freesia", "Freesia");
    }

    private void assertCatalogNames(String zh, String en) throws Exception {
        var rows = data(get("/page?templateType=SYSTEM&sendType=LOGIN_CODE")).path("records");
        assertThat(rows.size()).isEqualTo(2);
        for (var row : rows) {
            String product = "en".equals(row.path("language").asString()) ? en : zh;
            assertThat(row.path("subject").asString()).isEqualTo(product + " — " + row.path("name").asString());
        }
    }

    @Import(OperationAuditProbe.Configuration.class)
    @TestConfiguration static class AuditFault implements OperationAuditProbe {
        static volatile boolean failBrand;
        static volatile String failTarget;
        static volatile String loseEnableReceipt;
        @Override public void beforeOperation(OperationAudit event) {
            if (failBrand && event.success() && event.action().equals("settings:brand:update"))
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            if (event.success() && event.targetId() != null && event.targetId().equals(loseEnableReceipt)
                    && event.action().equals("system:mail-template:enable")) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override public void afterCommit() { throw new IllegalStateException("Fixture lost commit receipt"); }
                        });
            }
            if (event.success() && event.targetId() != null && event.targetId().equals(failTarget)
                    && event.action().equals("system:mail-template:enable")) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
    @Test void switchingCommitsWithItsAuditAndConcurrentSuccessfulSwitchesLeaveOneActivePerLanguage() throws Exception {
        String purpose = "REBIND_EMAIL_CODE";
        String a = createDefault(purpose, "en", 1), b = createDefault(purpose, "en", 0), c = createDefault(purpose, "zh", 1);
        AuditFault.failTarget = b;
        try { assertThat(command("PUT", "/update-enabled?id=" + b + "&enabled=1", null).statusCode()).isEqualTo(503); }
        finally { AuditFault.failTarget = null; }
        assertThat(data(get("/get?id=" + a)).path("enabled").asInt()).isEqualTo(1);
        assertThat(data(get("/get?id=" + b)).path("enabled").asInt()).isZero();
        var audits = data(call("GET", "/api/log/operation/observations?targetId=" + b, token, null));
        assertThat(audits.valueStream().filter(n -> n.path("action").asString().equals("system:mail-template:enable"))
                .map(n -> n.path("success").asBoolean()).toList()).containsExactly(false);

        var start = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> calls = List.of(a, b).stream().map(id -> pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return command("PUT", "/update-enabled?id=" + id + "&enabled=1", null).statusCode();
            })).toList();
            for (var response : calls) assertThat(response.get(20, TimeUnit.SECONDS)).isEqualTo(200);
        }
        var selected = data(get("/page?templateType=CUSTOM&sendType=" + purpose + "&language=en&enabled=1"));
        assertThat(selected.path("total").asInt()).isOne();
        assertThat(selected.path("records").get(0).path("id").asString()).isIn(a, b);
        assertThat(data(get("/get?id=" + c)).path("enabled").asInt()).isOne();
    }

    @Test void suppressedAuditInsertRollsBackTheTemplateSwitch() throws Exception {
        String first = createDefault("PASSWORD_RESET_CODE", "zh", 1);
        String second = createDefault("PASSWORD_RESET_CODE", "zh", 0);
        try (var db = ENV.connect(); var sql = db.createStatement()) {
            sql.execute("""
                    CREATE FUNCTION freesia.ignore_switch() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RETURN NULL; END $$;
                    CREATE TRIGGER ignore_switch BEFORE INSERT ON freesia.sys_operation_log
                    FOR EACH ROW WHEN (NEW.result=1 AND NEW.action='system:mail-template:enable')
                    EXECUTE FUNCTION freesia.ignore_switch()
                    """);
            try {
                assertThat(command("PUT", "/update-enabled?id=" + second + "&enabled=1", null).statusCode()).isEqualTo(503);
            } finally {
                sql.execute("DROP TRIGGER ignore_switch ON freesia.sys_operation_log; DROP FUNCTION freesia.ignore_switch()");
            }
        }
        assertThat(data(get("/get?id=" + first)).path("enabled").asInt()).isOne();
        assertThat(data(get("/get?id=" + second)).path("enabled").asInt()).isZero();
        var facts = data(call("GET", "/api/log/operation/observations?targetId=" + second, token, null));
        assertThat(facts.valueStream().filter(n -> n.path("action").asString().equals("system:mail-template:enable"))
                .map(n -> n.path("success").asBoolean()).toList()).containsExactly(false);
    }

    @Test void lostCommitAcknowledgmentIsConfirmedWithoutDoubleAuditOrSwitchReplay() throws Exception {
        String first = createDefault("PASSWORD_RESET_CODE", "en", 1), second = createDefault("PASSWORD_RESET_CODE", "en", 0);
        AuditFault.loseEnableReceipt = second;
        try { data(command("PUT", "/update-enabled?id=" + second + "&enabled=1", null)); }
        finally { AuditFault.loseEnableReceipt = null; }
        assertThat(data(get("/get?id=" + first)).path("enabled").asInt()).isZero();
        assertThat(data(get("/get?id=" + second)).path("enabled").asInt()).isOne();
        var facts = data(call("GET", "/api/log/operation/observations?targetId=" + second, token, null));
        assertThat(facts.valueStream().filter(n -> n.path("action").asString().equals("system:mail-template:enable"))
                .map(n -> n.path("success").asBoolean()).toList()).containsExactly(true);
    }

    @Test void templateWritesNeedTheSpecificEnablePermission() throws Exception {
        Map<String, String> options = new java.util.HashMap<>();
        for (var option : data(call("GET", "/api/role/permission-options", token, null)))
            options.put(option.path("authMark").asString(""), option.path("id").asString());
        String update = options.get("system:mail-template:update");
        String role = configuredRole((method, path, body) -> data(call(method, path, token, body)),
                "TPL_UPDATE", "Edit templates", "ALL", List.of(), List.of(update));
        String password = UUID.randomUUID().toString();
        data(call("POST", "/api/account", token, Map.of("username", "tpl-editor", "password", password, "roleIds", List.of(role))));
        String editor = data(call("POST", "/api/auth/login", null, Map.of("userName", "tpl-editor", "password", password))).path("token").asString();
        String id = createDefault("BIND_EMAIL_CODE", "zh", 0);
        var form = new LinkedHashMap<String, Object>(Map.of("id", id, "name", "renamed", "sendType", "BIND_EMAIL_CODE", "language", "zh"));
        data(call("PUT", "/api/mail-template/update", editor, form));
        form.put("enabled", 1);
        assertThat(call("PUT", "/api/mail-template/update", editor, form).statusCode()).isEqualTo(403);
        assertThat(call("PUT", "/api/mail-template/update-enabled?id=" + id + "&enabled=1", editor, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", "/api/mail-template/get?id=" + id, editor, null).statusCode()).isEqualTo(403);
        assertThat(data(get("/get?id=" + id)).path("enabled").asInt()).isZero();
        String enabler = operator("tpl-enabler", "enable", "SELF");
        data(call("PUT", "/api/mail-template/update-enabled?id=" + id + "&enabled=1", enabler, null));
    }
    @Test void bodyAndMetadataPermissionsAreIndependentAndCopiesUseTheStoredSource() throws Exception {
        String id = createDefault("PASSWORD_CHANGED_NOTICE", "en", 0);
        String builtin = data(get("/builtin?sendType=PASSWORD_CHANGED_NOTICE&language=en")).path("id").asString();
        String editor = operator("tpl-body", "editor", "SELF");
        String updater = operator("tpl-meta", "update", "ALL");
        String creator = operator("tpl-new", "create", "ALL");
        String base = "/api/mail-template";
        String body = "<p>Updated body</p>";
        var change = Map.of("id", id, "content", body);
        var form = new LinkedHashMap<String,Object>(Map.of("id", id, "name", "Revised notice", "sendType", "PASSWORD_CHANGED_NOTICE", "language", "en"));
        assertThat(call("PUT", base + "/update-content", updater, change).statusCode()).isEqualTo(403);
        assertThat(call("PUT", base + "/update", editor, form).statusCode()).isEqualTo(403);
        error(call("PUT", base + "/update-content", editor, Map.of("id", builtin, "content", body)), 403, 12007);
        assertThat(call("PUT", base + "/update-content", editor, Map.of("id", id, "content", "")).statusCode()).isEqualTo(400);
        data(call("PUT", base + "/update-content", editor, change));
        data(call("PUT", base + "/update", updater, form));
        form.put("content", "<p>Not authorized</p>");
        assertThat(call("PUT", base + "/update", updater, form).statusCode()).isEqualTo(403);
        form.put("copyFromId", builtin);
        assertThat(call("PUT", base + "/update", updater, form).statusCode()).isEqualTo(400);
        var saved = data(get("/get?id=" + id));
        assertThat(saved.path("content").asString()).isEqualTo(body);
        assertThat(saved.path("name").asString()).isEqualTo("Revised notice");
        form.remove("id"); form.remove("copyFromId"); form.put("name", "Copied notice");
        assertThat(call("POST", base + "/create", creator, form).statusCode()).isEqualTo(403);
        form.put("copyFromId", id);
        assertThat(call("POST", base + "/create", creator, form).statusCode()).isEqualTo(403);
        String copier = operator("tpl-copy", "create", "ALL", "query");
        String copy = data(call("POST", base + "/create", copier, form)).asString();
        assertThat(data(get("/get?id=" + copy)).path("content").asString()).isEqualTo(body);
    }

    @Test void aCreatorCanStartWithProgramContentWithoutReadingAnySavedOverrides() throws Exception {
        String base = "/api/mail-template";
        String purpose = "SENSITIVE_OPERATION_CODE";
        String secretSubject = "private override only";
        String id = data(command("POST", "/create", Map.of("name", "read boundary", "sendType", purpose, "language", "en",
                "subject", secretSubject, "enabled", 1))).asString();
        String creator = operator("tpl-creator", "create", "ALL");
        var metadata = data(call("GET", base + "/metadata", creator, null));
        assertThat(metadata.path("sendTypes").toString()).contains(purpose);
        String builtin = base + "/builtin?sendType=" + purpose + "&language=en";
        var source = data(call("GET", builtin, creator, null));
        assertThat(source.path("templateType").asString()).isEqualTo("SYSTEM");
        assertThat(source.toString()).doesNotContain(secretSubject, id);
        var draft = Map.of("sendType", purpose, "language", "en", "subject", source.path("subject").asString(), "content", source.path("content").asString());
        var preview = data(call("POST", base + "/preview", creator, draft));
        assertThat(preview.path("text").asString()).contains(metadata.path("previewSample").path("code").asString());
        var save = new LinkedHashMap<String,Object>(draft); save.put("name", "created from built-in");
        assertThat(data(call("POST", base + "/create", creator, save)).asString()).isNotEqualTo(id);
        for (String path : List.of("/page", "/page?templateType=CUSTOM", "/get?id=" + id))
            assertThat(call("GET", base + path, creator, null).statusCode()).isEqualTo(403);

        // Editing needs the fixed catalog metadata and sample preview, not the create-only starter lookup.
        String editor = operator("tpl-preview-editor", "update", "ALL");
        data(call("GET", base + "/metadata", editor, null));
        data(call("POST", base + "/preview", editor, draft));
        assertThat(call("GET", builtin, editor, null).statusCode()).isEqualTo(403);
        String local = operator("tpl-local-creator", "create", "SELF");
        assertThat(call("GET", base + "/metadata", local, null).statusCode()).isEqualTo(200);
        assertThat(call("GET", builtin, local, null).statusCode()).isEqualTo(200);
        assertThat(call("POST", base + "/preview", local, draft).statusCode()).isEqualTo(200);
    }

    @Test void previewAndFormalSaveEnforceTheSame512KiCharacterDocumentBoundary() throws Exception {
        int limit = 512 * 1024;
        var form = new LinkedHashMap<String,Object>(Map.of("sendType", "PASSWORD_CHANGED_NOTICE", "language", "en", "subject", "Notice"));
        form.put("content", "<p>" + "x".repeat(limit - 7) + "</p>");
        var preview = data(command("POST", "/preview", form));
        assertThat(preview.path("html").asString().length()).isEqualTo(limit);
        form.put("content", "x".repeat(limit + 1));
        assertSizeError(command("POST", "/preview", form));
        // Raw source fits. Only the serialization of the whole document (many separate text nodes) exceeds the cap.
        form.put("content", ("<p>{{username}} " + "& ".repeat(128) + "</p>").repeat(700));
        assertSizeError(command("POST", "/preview", form));
        form.put("name", "oversized draft");
        assertSizeError(command("POST", "/create", form));
        assertThat(data(get("/page?templateType=CUSTOM&name=oversized")).path("total").asLong()).isZero();
    }
    private void assertSizeError(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(400);
        var failure = json.readTree(response.body());
        assertThat(failure.path("code").asInt()).isEqualTo(12006);
        assertThat(failure.path("msg").asString()).isEqualTo("Shorten the message or simplify the layout.").doesNotContain("BODY_SIZE");
    }

    private String operator(String username, String operation, String scope, String... additional) throws Exception {
        var options = data(call("GET", "/api/role/permission-options", token, null));
        var operations = new HashSet<>(List.of(additional));
        operations.add(operation);
        var permissions = operations.stream().map(op -> options.valueStream()
                .filter(o -> ("system:mail-template:" + op).equals(o.path("authMark").asString("")))
                .findFirst().orElseThrow().path("id").asString()).toList();
        String roleCode = username.replace('-', '_').toUpperCase(java.util.Locale.ROOT);
        String role = configuredRole((method, path, body) -> data(call(method, path, token, body)),
                roleCode, username, scope, List.of(), permissions);
        String password = UUID.randomUUID().toString();
        data(call("POST", "/api/account", token, Map.of("username", username, "password", password, "roleIds", List.of(role))));
        return data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", password))).path("token").asString();
    }

    private String createDefault(String purpose, String language, int enabled) throws Exception {
        return data(command("POST", "/create", Map.of("name", "copy-" + UUID.randomUUID(), "sendType", purpose, "language", language, "enabled", enabled))).asString();
    }
    private void error(HttpResponse<String> response, int status, int code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("code").asInt()).isEqualTo(code);
    }

}
