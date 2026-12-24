package com.freesia.system.notification.template;

import com.freesia.common.error.ApiException;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.notification.api.*;
import com.freesia.system.notification.transport.LoopbackSmtp;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.security.SecureRandom;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/** S1 configures a real account. S3 observes only MailSender, the peer's TLS/MIME and public records. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Isolated("Uses a temporary JSSE default trust context, restored before another test can start")
class MailTemplateDeliveryTest extends TemplateHttpFixture {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @Override TestInfrastructure infrastructure() { return ENV; }
    private static final String KEY = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    @DynamicPropertySource static void credentials(DynamicPropertyRegistry p) {
        ENV.register(p);
        p.add("freesia.mail.credentials.current", () -> "v1");
        p.add("freesia.mail.credentials.keys.v1", () -> KEY);
    }
    @Autowired MailSender sender;

    @Test void renderedMessagesContainLiteralValuesInBothMimeAlternativesAndOnlyFallBackWithinTheSameLanguage() throws Exception {
        var identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(identity.trustedClient());
        SSLContext local = SSLContext.getInstance("TLS"), previous = SSLContext.getDefault();
        local.init(null, trust.getTrustManagers(), null); // the actual channel still authenticates and verifies the endpoint identity
        String group = data(call("POST", "/api/mail-group/create", token, Map.of("name", "template-loopback"))).asString();
        String purpose = "LOGIN_CODE";
        String custom = data(command("POST", "/create", Map.of("name", "en override", "language", "en", "sendType", purpose,
                "enabled", 1, "subject", "Sign in: {{username}}", "content", "<p>{{username}}: {{code}} ({{validityMinutes}} min)</p>"))).asString();
        String username = "**<b>A & B</b>** {{code}}";
        Map<String, ?> vars = Map.of("username", username, "code", "000042", "validityMinutes", 17);
        try {
            SSLContext.setDefault(local);
            var en = capture(identity, group, request("en", vars));
            assertThat(en.getSubject()).isEqualTo("Sign in: " + username);
            assertThat(part(en, "text/plain")).contains(username + ": 000042 (17 min)");
            assertThat(part(en, "text/html")).contains("**&lt;b&gt;A &amp; B&lt;/b&gt;** {{code}}: 000042 (17 min)").doesNotContain("<b>", "<strong>");
            var zh = capture(identity, group, request("zh", vars));
            assertThat(zh.getSubject()).contains("登录");
            assertThat(part(zh, "text/plain")).contains("登录", "000042", "17 分钟");
            data(command("PUT", "/update-enabled?id=" + custom + "&enabled=0", null));
            var builtin = capture(identity, group, request("en", vars));
            assertThat(builtin.getSubject()).contains("Login verification code");
            assertThat(part(builtin, "text/plain")).contains("login code is: 000042", "17 minutes");
            assertThat(part(builtin, "text/html")).contains("login code is: 000042", "17 minutes");
            data(command("PUT", "/update-enabled?id=" + custom + "&enabled=1", null));
            data(command("DELETE", "/delete?id=" + custom, null));
            assertThat(capture(identity, group, request("en", vars)).getSubject()).isEqualTo(builtin.getSubject());
        } finally { SSLContext.setDefault(previous); }
    }

    @Test void missingOrIllTypedInputsFailBeforeAcceptanceWithoutSubstitutingAnotherTemplate() throws Exception {
        data(command("POST", "/create", Map.of("name", "Requires application name", "sendType", "EMAIL_CHANGED_NOTICE", "language", "en",
                "enabled", 1, "subject", "{{appName}}", "content", "<p>{{username}}</p>")));
        for (Map<String, ?> variables : List.<Map<String, ?>>of(Map.of("username", "User"), Map.of("username", "User", "code", "012345"),
                Map.of("username", "User", "appName", "\nSensitiveValue"), Map.of("username", " ", "appName", "Freesia"))) {
            var invalid = new MailRequest(MailPurpose.EMAIL_CHANGED_NOTICE, "en", List.of("one@example.test"), List.of(), List.of(), null,
                    null, null, variables, List.of(), MailSource.system());
            assertThatExceptionOfType(ApiException.class).isThrownBy(() -> sender.send(invalid)).satisfies(e ->
                    assertThat(e.errorCode().code()).isIn(12006, 12012)).withMessageNotContaining("SensitiveValue");
            assertThatExceptionOfType(ApiException.class).isThrownBy(() -> sender.sendAsync(invalid));
        }
        for (Object notPositiveInteger : List.of("07", 2.5, true, 0, -1L)) {
            var invalid = request("zh", Map.of("username", "User", "code", "007", "validityMinutes", notPositiveInteger));
            assertThatExceptionOfType(ApiException.class).isThrownBy(() -> sender.send(invalid)).satisfies(e -> assertThat(e.errorCode().code()).isEqualTo(12006));
        }
    }

    @Test void repeatedValuesAreBoundedAcrossTheWholeRenderedMessageBeforeSendOrAsyncAcceptance() throws Exception {
        var template = new LinkedHashMap<String,Object>(Map.of("name", "bounded substitution", "sendType", "PASSWORD_CHANGED_NOTICE",
                "language", "en", "enabled", 1, "subject", "Notice", "content", "<p>{{username}}{{username}}</p><p>{{username}}{{username}}</p>"));
        String id = data(command("POST", "/create", template)).asString();
        for (String value : List.of("X".repeat(132_000), "&".repeat(32_000))) {
            var request = notice(value);
            for (Runnable send : List.<Runnable>of(() -> sender.send(request), () -> sender.sendAsync(request))) {
                assertThatExceptionOfType(ApiException.class).isThrownBy(send::run).satisfies(e -> {
                    assertThat(e.errorCode().code()).isEqualTo(12006);
                    assertThat(e.getMessage()).contains("BODY_SIZE");
                });
            }
        }
        template.put("id", id); template.put("subject", "{{username}}"); template.put("content", "<p>Notice</p>");
        data(command("PUT", "/update", template));
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> sender.send(notice("X".repeat(501)))).satisfies(e -> {
            assertThat(e.errorCode().code()).isEqualTo(12006);
            assertThat(e.getMessage()).contains("SUBJECT_SIZE");
        });
    }
    @Test void supplementaryCharactersCountOnceInBothPreviewAndDelivery() throws Exception {
        String title = "😀".repeat(251);
        String group = data(call("POST", "/api/mail-group/create", token, Map.of("name", "unicode-subject"))).asString();
        var msg = new MailRequest(MailPurpose.NOTIFICATION, "en", List.of("one@example.test"), null, null,
                title, "Unicode subject", null, null, null, MailSource.system());
        String preview = data(command("POST", "/preview", Map.of("sendType", "PASSWORD_CHANGED_NOTICE", "language", "en",
                "subject", title, "content", "<p>notice</p>"))).path("subject").asString();
        assertThat(preview).isEqualTo(title);
        var identity = LoopbackSmtp.identity(java.nio.file.Files.createTempDirectory(temporary, "unicode"), "IP:127.0.0.1");
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(identity.trustedClient());
        SSLContext local = SSLContext.getInstance("TLS"), previous = SSLContext.getDefault();
        local.init(null, trust.getTrustManagers(), null);
        try {
            SSLContext.setDefault(local);
            assertThat(capture(identity, group, msg).getSubject()).isEqualTo(preview);
        } finally { SSLContext.setDefault(previous); }
    }

    private static MailRequest notice(String username) {
        return new MailRequest(MailPurpose.PASSWORD_CHANGED_NOTICE, "en", List.of("one@example.test"), List.of(), List.of(),
                null, null, null, Map.of("username", username), List.of(), MailSource.system());
    }

    private static MailRequest request(String language, Map<String, ?> variables) {
        return new MailRequest(MailPurpose.LOGIN_CODE, language, List.of("one@example.test"), List.of(), List.of(),
                null, null, null, variables, List.of(), MailSource.system());
    }
    private MimeMessage capture(LoopbackSmtp.Identity identity, String group, MailRequest req) throws Exception {
        try (var peer = new LoopbackSmtp(identity, true)) {
            var input = new LinkedHashMap<String, Object>(Map.of("name", "loopback-" + UUID.randomUUID(), "groupId", group,
                    "username", LoopbackSmtp.USER, "password", LoopbackSmtp.PASSWORD, "host", "127.0.0.1", "port", peer.port(),
                    "fromAddress", "sender@example.test", "sslEnabled", 1, "starttls", 0, "enabled", 1));
            var id = data(call("POST", "/api/mail-account/create", token, input)).asString();
            try {
                var result = sender.send(req);
                assertThat(result.result()).isEqualTo(MailResult.Result.SMTP_ACCEPTED);
                peer.await();
                assertThat(peer.tlsEstablished && peer.authenticated).isTrue();
                assertThat(peer.submissions).isOne();
                assertThat(peer.recipients).containsExactly("one@example.test");
                String record = data(call("GET", "/api/mail-record/get?id=" + result.id(), token, null)).toString();
                assertThat(record).doesNotContain("000042", "A & B", "one@example.test");
                return peer.message();
            } finally { data(call("DELETE", "/api/mail-account/delete?id=" + id, token, null)); }
        }
    }
    private static String part(Part p, String type) throws Exception {
        if (p.isMimeType(type)) return (String) p.getContent();
        if (p.getContent() instanceof Multipart multipart) for (int i = 0; i < multipart.getCount(); i++) {
            String found = part(multipart.getBodyPart(i), type);
            if (found != null) return found;
        }
        return null;
    }
}
