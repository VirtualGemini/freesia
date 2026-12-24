package com.freesia.system.notification.template;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.MailAttachment;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailRequest;
import com.freesia.system.notification.api.MailResult;
import com.freesia.system.notification.api.MailSender;
import com.freesia.system.notification.api.MailSource;
import com.freesia.system.notification.transport.LoopbackSmtp;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.freesia.system.notification.api.MailResult.Result.SMTP_ACCEPTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * S1/S3 against real isolated PostgreSQL/Valkey and the production MailSender/TLS transport.
 * SQL checks ciphertext preservation, confidentiality and creator snapshots, never fabricated mail history.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Isolated("Restores the JVM default TLS trust context after using the loopback peer's ephemeral certificate")
class MailFoundationResilienceTest extends TemplateHttpFixture {
    private static final Infrastructure ENV = offlineInfrastructure();
    private static final MailResilienceTcpProxy POSTGRES =
            MailResilienceTcpProxy.open(ENV.pg().getHost(), ENV.pg().getMappedPort(5432));
    private static final MailResilienceTcpProxy VALKEY =
            MailResilienceTcpProxy.open(ENV.valkey().getHost(), ENV.valkey().getFirstMappedPort());
    private static final String KEY_V1 = key(), KEY_V2 = key();
    private static final AtomicReference<Map<String, String>> KEYS = new AtomicReference<>(Map.of());
    private static final String RECIPIENT = "resilience-recipient@example.test";
    private static final String SUBJECT = "resilience-private-subject-7N4K";
    private static final String BODY = "resilience-private-body-8J6P";
    private static final String USERNAME = "resilience-private-variable-4M9T";
    private static final String SMTP_REPLY = "resilience-private-smtp-reply-6H2W";
    private static final String ATTACHMENT = "resilience-private-attachment-3D5R";

    @Override Infrastructure infrastructure() { return ENV; }

    private static Infrastructure offlineInfrastructure() {
        var pg = new PostgreSQLContainer("postgres:18.4").withImagePullPolicy(ignored -> false);
        var valkey = new GenericContainer<>("valkey/valkey:8.1.6-alpine")
                .withImagePullPolicy(ignored -> false).withExposedPorts(6379);
        pg.start();
        valkey.start();
        return new Infrastructure(pg, valkey);
    }

    private static String key() {
        return Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    }

    @DynamicPropertySource static void deployment(DynamicPropertyRegistry properties) {
        ENV.register(properties);
        properties.add("server.address", () -> "127.0.0.1");
        properties.add("spring.datasource.url", () -> "jdbc:postgresql://127.0.0.1:" + POSTGRES.port()
                + "/" + ENV.pg().getDatabaseName() + "?connectTimeout=1&socketTimeout=2");
        properties.add("spring.datasource.hikari.connection-timeout", () -> "1000");
        properties.add("spring.datasource.hikari.validation-timeout", () -> "500");
        properties.add("spring.data.redis.host", () -> "127.0.0.1");
        properties.add("spring.data.redis.port", VALKEY::port);
        properties.add("spring.data.redis.connect-timeout", () -> "500ms");
        properties.add("spring.data.redis.timeout", () -> "500ms");
        // Deployment inputs only: no credential bean, mapper, transport or audit implementation is replaced.
        properties.add("freesia.mail.credentials.current", () -> KEYS.get().get("current"));
        properties.add("freesia.mail.credentials.keys.v1", () -> KEYS.get().get("v1"));
        properties.add("freesia.mail.credentials.keys.v2", () -> KEYS.get().get("v2"));
    }

    @Autowired MailSender sender;
    @Autowired JdbcClient jdbc;
    @Autowired Environment environment;
    private final List<String> accounts = new ArrayList<>();
    private final List<String> groups = new ArrayList<>();
    private final List<String> templates = new ArrayList<>();
    private final List<String> auditTargets = new ArrayList<>();
    private final CapturedLogs logs = new CapturedLogs();
    private LoopbackSmtp.Identity identity;
    private SSLContext previousTrust;
    private UUID actor;

    @BeforeAll void observeRealDeployment() throws Exception {
        assertThat(environment.getProperty("freesia.mail.credentials.current")).isNull();
        assertThat(environment.getProperty("freesia.mail.credentials.keys.v1")).isNull();
        assertThat(environment.getProperty("freesia.mail.credentials.keys.v2")).isNull();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        logs.start();
        root.addAppender(logs);
        actor = UUID.fromString(data(call("GET", "/api/account/info", token, null)).path("accountId").asString());
        identity = LoopbackSmtp.identity(temporary, "IP:127.0.0.1");
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(identity.trustedClient());
        var local = SSLContext.getInstance("TLS");
        local.init(null, trust.getTrustManagers(), null);
        previousTrust = SSLContext.getDefault();
        SSLContext.setDefault(local);
    }

    @AfterAll void restoreTrust() throws Exception {
        if (previousTrust != null) SSLContext.setDefault(previousTrust);
        ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
        logs.stop();
        POSTGRES.close();
        VALKEY.close();
    }

    @AfterEach void cleanOnlyOwnedFixturesAndScanSecrets() throws Exception {
        POSTGRES.reconnect();
        VALKEY.reconnect();
        awaitReady();
        for (String id : accounts) {
            if (call("GET", "/api/mail-account/get?id=" + id, token, null).statusCode() == 200)
                data(call("DELETE", "/api/mail-account/delete?id=" + id, token, null));
        }
        for (String id : templates) data(command("DELETE", "/delete?id=" + id, null));
        for (String id : groups) data(call("DELETE", "/api/mail-group/delete?id=" + id, token, null));
        accounts.clear();
        groups.clear();
        templates.clear();
        for (String id : auditTargets) {
            JsonNode audit = data(call("GET", "/api/log/operation/observations?targetId=" + id, token, null));
            assertThat(audit.size()).as("the confidentiality observation includes actual audit facts").isPositive();
            safe(audit.toString());
        }
        auditTargets.clear();
        // Actual values in template definitions and sender configuration are deliberately excluded.
        for (String table : List.of("mail_message", "mail_attempt", "mail_target", "mail_attempt_target", "sys_operation_log"))
            for (String row : jdbc.sql("SELECT to_jsonb(t)::text FROM freesia." + table + " t").query(String.class).list())
                safe(row);
        String recordedLogs = logs.text();
        safe(recordedLogs);
        for (String encoded : List.of(LoopbackSmtp.USER,
                Base64.getEncoder().encodeToString(LoopbackSmtp.PASSWORD.getBytes(StandardCharsets.UTF_8)),
                Base64.getEncoder().encodeToString((LoopbackSmtp.USER + "\0" + LoopbackSmtp.USER + "\0"
                        + LoopbackSmtp.PASSWORD).getBytes(StandardCharsets.UTF_8))))
            assertThat(recordedLogs.contains(encoded)).as("logs exclude SMTP authentication material").isFalse();
        safe(Files.readString(temporary.resolve("bootstrap.log")));
        KEYS.set(Map.of());
    }

    @Test @Order(1)
    void missingKeysLeaveTemplatesRecordsAndMetadataAvailableAndRejectOnlySecretOperations() throws Exception {
        // The application and the real bootstrap/login fixture have already started without any mail key.
        String template = editableTemplate();
        editAndPreview(template, "Created without an SMTP key");
        assertThat(page("size=1").path("total").asLong()).isZero();
        String group = group();
        try (var route = MailResilienceTcpProxy.open("127.0.0.1", 1)) {
            var input = accountInput(group, route.port(), 10);
            error(call("POST", "/api/mail-account/create", token, input), 503, 12004);
            assertThat(data(call("GET", "/api/mail-account/page", token, null)).path("total").asLong()).isZero();
            KEYS.set(Map.of("current", "v1", "v1", KEY_V1));
            String account = createAccount(input);
            Ciphertext original = ciphertext(account);
            MailResult completed = send(route, direct(), false);
            JsonNode historical = detail(completed.id());
            KEYS.set(Map.of());
            input.put("id", account);
            input.put("password", "");
            input.put("remark", "Metadata remains editable without a key");
            data(call("PUT", "/api/mail-account/update", token, input));
            input.put("password", LoopbackSmtp.PASSWORD);
            error(call("PUT", "/api/mail-account/update", token, input), 503, 12004);
            int connections = route.acceptedConnections();
            error(call("POST", "/api/mail-account/test", token, testInput(account)), 503, 12004);
            denied(12004, () -> sender.send(direct()));
            assertThat(route.acceptedConnections()).isEqualTo(connections);
            assertThat(ciphertext(account)).isEqualTo(original);
            assertThat(detail(completed.id())).isEqualTo(historical);
            assertPage(page("accountId=" + account), 1, 1, List.of(completed.id().toString()));
            assertThat(data(call("GET", "/api/mail-account/get?id=" + account, token, null))
                    .path("passwordSet").asBoolean()).isTrue();
            editAndPreview(template, "Edited while the SMTP key is unavailable");
            KEYS.set(Map.of("current", "v1", "v1", KEY_V1));
            assertThat(send(route, direct(), false).result()).isEqualTo(SMTP_ACCEPTED);
            assertThat(ciphertext(account)).isEqualTo(original);
        }
    }

    @Test @Order(2)
    void keyRotationPreservesOldCiphertextAndADecryptionFailureIsIsolatedAndRecoverable() throws Exception {
        KEYS.set(Map.of("current", "v1", "v1", KEY_V1));
        String group = group();
        try (var primary = MailResilienceTcpProxy.open("127.0.0.1", 1);
             var backup = MailResilienceTcpProxy.open("127.0.0.1", 1)) {
            var oldInput = accountInput(group, primary.port(), 1);
            String old = createAccount(oldInput);
            Ciphertext v1 = ciphertext(old);
            assertThat(v1.version()).isEqualTo("v1");
            KEYS.set(Map.of("current", "v2", "v1", KEY_V1, "v2", KEY_V2));
            data(call("GET", "/api/mail-account/get?id=" + old, token, null));
            data(call("GET", "/api/mail-account/page", token, null));
            assertThat(send(primary, direct(), false).result()).isEqualTo(SMTP_ACCEPTED);
            assertThat(ciphertext(old)).isEqualTo(v1);
            String fresh = createAccount(accountInput(group, backup.port(), 2));
            assertThat(ciphertext(fresh).version()).isEqualTo("v2");
            KEYS.set(Map.of("current", "v2", "v2", KEY_V2));
            int unusedPrimary = primary.acceptedConnections();
            error(call("POST", "/api/mail-account/test", token, testInput(old)), 503, 12004);
            MailResult withoutOldKey = send(backup, direct(), false);
            assertOnlyAccount(withoutOldKey, fresh);
            assertThat(primary.acceptedConnections()).isEqualTo(unusedPrimary);
            assertThat(ciphertext(old)).isEqualTo(v1);
            KEYS.set(Map.of("current", "v2", "v1", KEY_V1, "v2", KEY_V2));
            assertOnlyAccount(send(primary, direct(), false), old);
            assertThat(ciphertext(old)).isEqualTo(v1);
            // Corrupt the actual GCM authentication tag. Do not replace the credential implementation.
            byte[] corrupt = Base64.getDecoder().decode(v1.cipher());
            corrupt[corrupt.length - 1] ^= 1;
            String damaged = Base64.getEncoder().encodeToString(corrupt);
            jdbc.sql("UPDATE freesia.mail_account SET secret_cipher=:cipher WHERE id=:id")
                    .param("cipher", damaged).param("id", UUID.fromString(old)).update();
            unusedPrimary = primary.acceptedConnections();
            error(call("POST", "/api/mail-account/test", token, testInput(old)), 503, 12004);
            assertOnlyAccount(send(backup, direct(), false), fresh);
            assertThat(primary.acceptedConnections()).isEqualTo(unusedPrimary);
            assertThat(ciphertext(old)).isEqualTo(new Ciphertext("v1", damaged));
            oldInput.put("id", old);
            data(call("PUT", "/api/mail-account/update", token, oldInput));
            Ciphertext replaced = ciphertext(old);
            assertThat(replaced.version()).isEqualTo("v2");
            assertThat(replaced.equals(v1)).isFalse();
            assertOnlyAccount(send(primary, direct(), false), old);
            assertThat(ciphertext(old)).isEqualTo(replaced);
        }
    }

    @Test @Order(3)
    void realRecordFiltersCountLogicalMessagesAndPreserveHistoryAcrossDeletionDuringSmtp() throws Exception {
        KEYS.set(Map.of("current", "v1", "v1", KEY_V1));
        String group = group();
        try (var route = MailResilienceTcpProxy.open("127.0.0.1", 1)) {
            var input = accountInput(group, route.port(), 1);
            String account = createAccount(input);
            MailResult sync = send(route, direct(), false);
            MailResult async = send(route, notice(), true);
            UUID tested;
            try (var peer = new LoopbackSmtp(identity, true, script -> script.finalReply = "550 " + SMTP_REPLY)) {
                route.target(peer.port());
                var response = data(call("POST", "/api/mail-account/test", token, testInput(account)));
                assertThat(response.path("result").asString()).isEqualTo("NOT_ACCEPTED_PERMANENT");
                assertThat(response.path("attemptCount").asInt()).isOne();
                tested = UUID.fromString(response.path("id").asString());
                auditTargets.add(tested.toString());
                peer.await();
                assertThat(peer.submissions).isOne();
            }
            for (UUID message : List.of(sync.id(), async.id(), tested)) {
                assertThat(jdbc.sql("""
                        SELECT bool_and(m.creator_id=? AND m.creator_name='template-owner'
                            AND (m.creator_id,m.creator_name) IS NOT DISTINCT FROM (t.creator_id,t.creator_name)
                            AND (m.creator_id,m.creator_name) IS NOT DISTINCT FROM (a.creator_id,a.creator_name)
                            AND (m.creator_id,m.creator_name) IS NOT DISTINCT FROM (atg.creator_id,atg.creator_name))
                        FROM freesia.mail_message m JOIN freesia.mail_target t ON t.message_id=m.id
                        JOIN freesia.mail_attempt a ON a.message_id=m.id
                        JOIN freesia.mail_attempt_target atg ON atg.attempt_id=a.id AND atg.target_id=t.id WHERE m.id=?
                        """).param(actor).param(message).query(Boolean.class).single()).isTrue();
            }
            JsonNode old = detail(sync.id()), middle = detail(async.id()), last = detail(tested);
            // Use the public PostgreSQL timestamps, not an assumption that the Docker VM and host clocks agree.
            Instant start = Instant.parse(old.path("createdAt").asString());
            Instant end = Instant.parse(last.path("createdAt").asString());
            assertThat(start).isBefore(Instant.parse(middle.path("createdAt").asString()));
            assertThat(Instant.parse(middle.path("createdAt").asString())).isBefore(end);
            assertThat(Instant.parse(last.path("finishedAt").asString())).isAfterOrEqualTo(end);
            var expected = List.of(tested.toString(), async.id().toString(), sync.id().toString());
            String filter = "accountId=" + account + "&from=" + start + "&to=" + end.plusSeconds(1);
            JsonNode first = page(filter + "&size=2"), second = page(filter + "&size=2&page=2");
            assertPage(first, 3, 2, expected.subList(0, 2));
            assertPage(second, 3, 2, expected.subList(2, 3));
            assertPage(page(filter + "&size=2&page=3"), 3, 2, List.of());
            assertThat(page(filter + "&size=2")).isEqualTo(first);
            assertThat(page(filter + "&size=2&page=2")).isEqualTo(second);
            assertPage(page(filter + "&purpose=NOTIFICATION"), 1, 1, List.of(sync.id().toString()));
            assertPage(page(filter + "&purpose=PASSWORD_CHANGED_NOTICE"), 1, 1, List.of(async.id().toString()));
            assertPage(page(filter + "&purpose=ACCOUNT_TEST&result=NOT_ACCEPTED_PERMANENT"), 1, 1, List.of(tested.toString()));
            assertPage(page(filter + "&result=SMTP_ACCEPTED"), 2, 1, expected.subList(1, 3));
            assertPage(page(filter + "&purpose=ACCOUNT_TEST&result=SMTP_ACCEPTED"), 0, 0, List.of());
            assertPage(page("accountId=" + account + "&from=" + start + "&to=" + end), 2, 1, expected.subList(1, 3));
            assertThat(old.path("targets").size()).isEqualTo(3);
            assertThat(old.path("attempts").get(0).path("targets")).isEqualTo(old.path("targets"));
            assertThat(middle.path("purpose").asString()).isEqualTo("PASSWORD_CHANGED_NOTICE");
            var release = new CountDownLatch(1);
            try (var peer = new LoopbackSmtp(identity, true, script -> script.finalReplyGate = release)) {
                route.target(peer.port());
                var inFlight = sender.sendAsync(direct()).toCompletableFuture();
                try {
                    assertThat(peer.dotSeen.await(8, TimeUnit.SECONDS)).isTrue();
                    assertThat(inFlight.isDone()).isFalse();
                    data(call("DELETE", "/api/mail-account/delete?id=" + account, token, null));
                    error(call("GET", "/api/mail-account/get?id=" + account, token, null), 404, 12002);
                    error(call("POST", "/api/mail-account/test", token, testInput(account)), 404, 12002);
                    assertThat(detail(sync.id())).isEqualTo(old);
                    assertThat(detail(async.id())).isEqualTo(middle);
                    assertThat(detail(tested)).isEqualTo(last);
                } finally { release.countDown(); }
                MailResult finished = inFlight.get(10, TimeUnit.SECONDS);
                assertThat(finished.result()).isEqualTo(SMTP_ACCEPTED);
                auditTargets.add(finished.id().toString());
                JsonNode historical = detail(finished.id());
                assertThat(historical.path("accountName").asString()).isEqualTo(input.get("name"));
                assertOnlyAccount(finished, account);
                assertThat(historical.path("targets").size()).isEqualTo(3);
                assertThat(detail(finished.id())).isEqualTo(historical);
                assertPage(page("accountId=" + account), 4, 1,
                        List.of(finished.id().toString(), tested.toString(), async.id().toString(), sync.id().toString()));
                peer.await();
                assertThat(peer.submissions).isOne();
            }
            assertThat(route.acceptedConnections()).isEqualTo(4);
        }
    }

    @Test @Order(4)
    void postgresAndValkeyWireRecoveryNeverReplaysMailAndLeavesIndependentEndpointsAvailable() throws Exception {
        KEYS.set(Map.of("current", "v1", "v1", KEY_V1));
        String template = editableTemplate(), group = group();
        try (var route = MailResilienceTcpProxy.open("127.0.0.1", 1)) {
            String account = createAccount(accountInput(group, route.port(), 1));
            var release = new CountDownLatch(1);
            MailResult known;
            JsonNode prepared;
            try (var peer = new LoopbackSmtp(identity, true, script -> script.finalReplyGate = release)) {
                route.target(peer.port());
                var pending = sender.sendAsync(direct()).toCompletableFuture();
                try {
                    assertThat(peer.dotSeen.await(8, TimeUnit.SECONDS)).isTrue();
                    UUID id = UUID.fromString(page("accountId=" + account).path("records").get(0).path("id").asString());
                    prepared = detail(id);
                    POSTGRES.disconnect(); // Real TCP loss after DATA; SMTP itself can still return a reliable final 250.
                } finally { release.countDown(); }
                try {
                    known = pending.get(25, TimeUnit.SECONDS);
                    assertThat(known.result()).isEqualTo(SMTP_ACCEPTED);
                    assertThat(known.recordConfirmed()).isFalse();
                    assertThat(known.attemptCount()).isOne();
                    independentEndpointsRemainAvailable();
                    assertThat(call("GET", "/actuator/health/readiness", null, null).statusCode()).isEqualTo(503);
                    peer.await();
                    assertThat(peer.submissions).isOne();
                } finally { POSTGRES.reconnect(); }
            }
            awaitReady();
            auditTargets.add(known.id().toString());
            JsonNode unconfirmed = detail(known.id());
            assertThat(unconfirmed).isEqualTo(prepared);
            assertThat(unconfirmed.path("result").asString()).isEqualTo("EXECUTION_UNCONFIRMED");
            assertThat(unconfirmed.path("attemptCount").isNull()).isTrue();
            assertThat(route.acceptedConnections()).isOne();
            editAndPreview(template, "Template editing recovered after PostgreSQL");
            assertThat(detail(known.id())).isEqualTo(unconfirmed);
            assertOnlyAccount(send(route, direct(), false), account); // Only a new explicit call starts another mail.
            assertThat(detail(known.id())).isEqualTo(unconfirmed);
            int connections = route.acceptedConnections();
            long count = page("accountId=" + account).path("total").asLong();
            VALKEY.disconnect();
            try {
                error(call("POST", "/api/mail-account/test", token, testInput(account)), 503, 503);
                independentEndpointsRemainAvailable();
                assertThat(call("GET", "/actuator/health/readiness", null, null).statusCode()).isEqualTo(503);
                assertThat(route.acceptedConnections()).isEqualTo(connections);
            } finally { VALKEY.reconnect(); }
            awaitReady();
            assertThat(data(call("GET", "/api/account/info", token, null)).path("accountId").asString()).isNotBlank();
            assertThat(page("accountId=" + account).path("total").asLong()).isEqualTo(count);
            assertThat(detail(known.id())).isEqualTo(unconfirmed);
            editAndPreview(template, "Template editing recovered after Valkey");
            try (var peer = new LoopbackSmtp(identity, true)) {
                route.target(peer.port());
                var explicit = data(call("POST", "/api/mail-account/test", token, testInput(account)));
                assertThat(explicit.path("result").asString()).isEqualTo("SMTP_ACCEPTED");
                assertThat(explicit.path("attemptCount").asInt()).isOne();
                auditTargets.add(explicit.path("id").asString());
                peer.await();
                assertThat(peer.submissions).isOne();
            }
            assertThat(route.acceptedConnections()).isEqualTo(connections + 1);
            assertThat(page("accountId=" + account).path("total").asLong()).isEqualTo(count + 1);
            assertThat(detail(known.id())).isEqualTo(unconfirmed);
        }
    }

    private MailResult send(MailResilienceTcpProxy route, MailRequest request, boolean async) throws Exception {
        try (var peer = new LoopbackSmtp(identity, true)) {
            route.target(peer.port());
            MailResult result = async ? sender.sendAsync(request).toCompletableFuture().get(10, TimeUnit.SECONDS) : sender.send(request);
            assertThat(result.result()).isEqualTo(SMTP_ACCEPTED);
            assertThat(result.recordConfirmed()).isTrue();
            assertThat(result.attemptCount()).isOne();
            auditTargets.add(result.id().toString());
            peer.await();
            assertThat(peer.tlsEstablished && peer.authenticated).isTrue();
            assertThat(peer.submissions).isOne();
            assertThat(peer.recipients).containsExactlyElementsOf(request.to());
            safe(detail(result.id()).toString());
            JsonNode audit = data(call("GET", "/api/log/operation/observations?targetId=" + result.id(), token, null));
            assertThat(audit.valueStream().map(row -> row.path("action").asString()).toList())
                    .containsExactly("mail:send:trigger");
            safe(audit.toString());
            return result;
        }
    }

    private MailRequest direct() {
        return new MailRequest(MailPurpose.NOTIFICATION, "en",
                List.of(RECIPIENT, "copy-recipient@example.test", "blind-recipient@example.test"), List.of(), List.of(),
                SUBJECT, BODY, null, Map.of(),
                List.of(MailAttachment.attachment(ATTACHMENT, () -> new ByteArrayInputStream(BODY.getBytes(StandardCharsets.UTF_8)),
                        "application/octet-stream")), source());
    }

    private MailRequest notice() {
        return new MailRequest(MailPurpose.PASSWORD_CHANGED_NOTICE, "en", List.of(RECIPIENT), List.of(), List.of(),
                null, null, null, Map.of("username", USERNAME, "appName", USERNAME), List.of(), source());
    }

    private MailSource source() { return new MailSource(actor, null, "resilience-fixture"); }

    private String group() throws Exception {
        String id = data(call("POST", "/api/mail-group/create", token, Map.of("name", "resilience-" + UUID.randomUUID()))).asString();
        groups.add(id);
        auditTargets.add(id);
        return id;
    }

    private Map<String, Object> accountInput(String group, int port, int priority) {
        return new LinkedHashMap<>(Map.of("groupId", group, "name", "resilience-" + UUID.randomUUID(),
                "username", LoopbackSmtp.USER, "password", LoopbackSmtp.PASSWORD, "fromAddress", "sender@example.test",
                "host", "127.0.0.1", "port", port, "sslEnabled", 1, "starttls", 0, "priority", priority));
    }

    private String createAccount(Map<String, Object> input) throws Exception {
        String id = data(call("POST", "/api/mail-account/create", token, input)).asString();
        accounts.add(id);
        auditTargets.add(id);
        String projection = data(call("GET", "/api/mail-account/get?id=" + id, token, null)).toString();
        safe(projection);
        assertThat(projection.contains(ciphertext(id).cipher())).as("account query excludes stored ciphertext").isFalse();
        assertThat(projection).doesNotContain("\"password\"", "secretCipher", "secretKeyVersion");
        return id;
    }

    private Map<String, String> testInput(String account) {
        return Map.of("id", account, "toEmail", RECIPIENT, "language", "en");
    }

    private String editableTemplate() throws Exception {
        String id = data(command("POST", "/create", Map.of("name", "resilience-" + UUID.randomUUID(),
                "sendType", "EMAIL_CHANGED_NOTICE", "language", "en"))).asString();
        templates.add(id);
        auditTargets.add(id);
        return id;
    }

    private void editAndPreview(String id, String title) throws Exception {
        var input = Map.of("id", id, "name", "resilience editable", "sendType", "EMAIL_CHANGED_NOTICE", "language", "en",
                "subject", title, "content", "<p>Hello {{username}}</p>");
        data(command("PUT", "/update", input));
        assertThat(data(get("/get?id=" + id)).path("subject").asString()).isEqualTo(title);
        JsonNode rendered = data(command("POST", "/preview", Map.of("sendType", "EMAIL_CHANGED_NOTICE", "language", "en",
                "subject", title, "content", "<p>Hello {{username}}</p>")));
        assertThat(rendered.path("subject").asString()).isEqualTo(title);
        assertThat(rendered.path("html").asString()).contains("Hello").doesNotContain("{{username}}");
        assertThat(rendered.path("text").asString()).contains("Hello").doesNotContain("{{username}}");
    }

    private JsonNode detail(UUID id) throws Exception {
        JsonNode result = data(call("GET", "/api/mail-record/get?id=" + id, token, null));
        safe(result.toString());
        return result;
    }

    private JsonNode page(String filter) throws Exception {
        JsonNode result = data(call("GET", "/api/mail-record/page?" + filter, token, null));
        safe(result.toString());
        return result;
    }

    private void assertOnlyAccount(MailResult result, String account) throws Exception {
        JsonNode record = detail(result.id());
        assertThat(record.path("accountId").asString()).isEqualTo(account);
        assertThat(record.path("attempts").size()).isOne();
        assertThat(record.path("attempts").get(0).path("accountId").asString()).isEqualTo(account);
    }

    private void assertPage(JsonNode page, long total, long pages, List<String> ids) {
        assertThat(page.path("total").asLong()).isEqualTo(total);
        assertThat(page.path("pages").asLong()).isEqualTo(pages);
        assertThat(page.path("records").valueStream().map(row -> row.path("id").asString()).toList())
                .containsExactlyElementsOf(ids);
    }

    private record Ciphertext(String version, String cipher) {
        @Override public String toString() { return "Ciphertext[redacted]"; }
    }

    private Ciphertext ciphertext(String id) {
        return jdbc.sql("SELECT secret_key_version,secret_cipher FROM freesia.mail_account WHERE id=:id")
                .param("id", UUID.fromString(id))
                .query((rs, row) -> new Ciphertext(rs.getString(1), rs.getString(2))).single();
    }

    private void independentEndpointsRemainAvailable() throws Exception {
        assertThat(call("GET", "/actuator/health/liveness", null, null).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/api/product", null, null).statusCode()).isEqualTo(200);
    }

    private void awaitReady() throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        do {
            if (call("GET", "/actuator/health/readiness", null, null).statusCode() == 200) return;
            TimeUnit.MILLISECONDS.sleep(100);
        } while (Instant.now().isBefore(deadline));
        throw new AssertionError("The isolated PostgreSQL/Valkey connections did not recover");
    }

    private void error(HttpResponse<String> response, int status, int code) {
        safe(response.body());
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("code").asInt()).isEqualTo(code);
        assertThat(response.headers().firstValue("X-Trace-Id")).isPresent();
    }

    private void denied(int code, Runnable invocation) {
        assertThatExceptionOfType(ApiException.class).isThrownBy(invocation::run)
                .satisfies(error -> {
                    assertThat(error.errorCode().code()).isEqualTo(code);
                    var diagnostic = new StringWriter();
                    error.printStackTrace(new PrintWriter(diagnostic));
                    safe(diagnostic.toString());
                });
    }

    private void safe(String observation) {
        for (String secret : Set.of(RECIPIENT, "copy-recipient@example.test", "blind-recipient@example.test", SUBJECT,
                BODY, USERNAME, SMTP_REPLY, ATTACHMENT, LoopbackSmtp.PASSWORD, KEY_V1, KEY_V2))
            assertThat(observation.contains(secret)).as("mail output excludes sentinel material").isFalse();
        if (token != null && !token.isBlank())
            assertThat(observation.contains(token)).as("mail output excludes the access token").isFalse();
    }

    private static final class CapturedLogs extends AppenderBase<ILoggingEvent> {
        private final ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<>();
        @Override protected void append(ILoggingEvent event) {
            events.add(event.getFormattedMessage());
            if (event.getThrowableProxy() != null) events.add(ThrowableProxyUtil.asString(event.getThrowableProxy()));
        }
        String text() { return String.join("\n", events); }
    }
}
