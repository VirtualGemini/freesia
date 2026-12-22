package com.freesia.system.notification.internal.transport.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.notification.api.*;
import com.freesia.system.notification.internal.delivery.service.MailTransport;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.transport.LoopbackSmtp;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.InputStreamSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.*;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.net.http.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static com.freesia.system.notification.api.MailResult.Result.*;
import static org.assertj.core.api.Assertions.*;

/** S3 through the production MailSender, isolated real PG/Valkey and an authenticated loopback TLS peer.
 * In the adapter package only to supply an ephemeral trust anchor (never weaken global JSSE trust). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MailDeliveryS3Test.LocalTrust.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class MailDeliveryS3Test {
    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:18.4");
    static final GenericContainer<?> VK = new GenericContainer<>("valkey/valkey:8.1.6-alpine").withExposedPorts(6379);
    static { PG.start(); VK.start(); }
    static final String KEY = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    static final AtomicInteger calls = new AtomicInteger();
    static final AtomicBoolean loseAuditReceipt = new AtomicBoolean();
    static LoopbackSmtp.Identity identity;
    // Spring may construct this context before JUnit injects @TempDir for a PER_CLASS instance.
    // Do not unlink this JVM-lifetime owner directory at the end of a test while its JVM still runs.
    static final String OWNER_DIRECTORY = newOwnerDirectory();
    private static String newOwnerDirectory() {
        try { return Files.createTempDirectory("freesia-mail-s3-owners-", PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString("rwx------"))).toRealPath().toString(); }
        catch (IOException unavailable) { throw new UncheckedIOException(unavailable); }
    }
    @DynamicPropertySource static void infrastructure(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", PG::getJdbcUrl); p.add("spring.datasource.username", PG::getUsername);
        p.add("spring.datasource.password", PG::getPassword); p.add("spring.data.redis.host", VK::getHost);
        p.add("spring.data.redis.port", VK::getFirstMappedPort); p.add("spring.data.redis.password", () -> "");
        p.add("freesia.s3.in-process-peer", () -> true);
        p.add("freesia.mail.owner-directory", () -> OWNER_DIRECTORY);
        p.add("freesia.mail.credentials.current", () -> "v1"); p.add("freesia.mail.credentials.keys.v1", () -> KEY);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="freesia.s3.in-process-peer", havingValue="true")
    static class LocalTrust {
        @Bean @Primary MailTransport trustedPeer() {
            return (account, password, envelope) -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(account.host()).isEqualTo("127.0.0.1"); // fixture never contacts a real mailbox/server
                calls.incrementAndGet();
                try { return new SmtpEmailChannel(identity.trustedClient()).deliver(account, password, envelope); }
                catch (GeneralSecurityException invalidFixture) { throw new AssertionError(invalidFixture); }
            };
        }
        @EventListener void committedButUnacknowledged(OperationAudit event) {
            if (event.action().equals("mail:send:trigger") && loseAuditReceipt.getAndSet(false)) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() { throw new IllegalStateException("fixture lost audit commit receipt"); }
                });
            }
        }
    }

    @Autowired MailSender sender;
    @Autowired JdbcClient jdbc;
    @Autowired javax.sql.DataSource database;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @LocalServerPort int port;
    @TempDir static Path temp;
    final JsonMapper json = JsonMapper.builder().build();
    final HttpClient http = HttpClient.newHttpClient();
    final List<UUID> accounts = new ArrayList<>();
    UUID actor, group;
    String token;

    @BeforeAll void bootstrap() throws Exception {
        identity = LoopbackSmtp.identity(temp, "IP:127.0.0.1");
        Path file = temp.resolve("bootstrap"); String initial = UUID.randomUUID().toString(); Files.writeString(file, initial);
        Process cli = child(SystemTestApplication.class, "bootstrap-admin", "--username=s3-owner", "--password-file=" + file)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            assertThat(cli.waitFor(60, TimeUnit.SECONDS)).as("bootstrap CLI finished").isTrue();
            assertThat(cli.exitValue()).as("bootstrap CLI exit status").isZero();
        } finally { if (cli.isAlive()) cli.destroyForcibly(); }
        token = call("POST", "/api/auth/login", Map.of("userName", "s3-owner", "password", initial)).path("token").asString();
        actor = UUID.fromString(call("GET", "/api/account/info", null).path("accountId").asString());
        group = UUID.fromString(call("POST", "/api/mail-group/create", Map.of("name", "S3 local" )).asString());
    }
    /** The Sa-Token context is JVM-global. Do not initialize or close another boot context in this test JVM. */
    private static ProcessBuilder child(Class<?> main, String... args) {
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-cp", classpath, main.getName()));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        process.environment().putAll(Map.of("SPRING_PROFILES_ACTIVE", "test", "SPRING_DATASOURCE_URL", PG.getJdbcUrl(),
                "SPRING_DATASOURCE_USERNAME", PG.getUsername(), "SPRING_DATASOURCE_PASSWORD", PG.getPassword(),
                "SPRING_DATA_REDIS_HOST", VK.getHost(), "SPRING_DATA_REDIS_PORT", VK.getFirstMappedPort().toString(),
                "SPRING_DATA_REDIS_PASSWORD", "", "FREESIA_MAIL_CREDENTIALS_CURRENT", "v1", "FREESIA_MAIL_CREDENTIALS_KEYS_V1", KEY));
        process.environment().put("FREESIA_MAIL_OWNERDIRECTORY", OWNER_DIRECTORY);
        return process;
    }

    /** Only test-process stdin/stdout is used. No arbitrary-content HTTP endpoint or child execution token. */
    private static final class OtherInstance implements AutoCloseable {
        private final Process process;
        private final BufferedWriter commands;
        private final BlockingQueue<String> markers = new LinkedBlockingQueue<>();
        OtherInstance() throws Exception { this(false); }
        OtherInstance(boolean trustFixture) throws Exception {
            var child = child(CompetingMailProcess.class);
            if (trustFixture) {
                Path file = Files.createTempFile(temp, "public-fixture-ca", ".p12");
                String pin = UUID.randomUUID().toString();
                try (var output = Files.newOutputStream(file)) { identity.trustedClient().store(output, pin.toCharArray()); }
                child.environment().put("FREESIA_S3_CRASHPEER", "true");
                child.environment().put("S3_TRUST_FILE", file.toString()); child.environment().put("S3_TRUST_PIN", pin);
            }
            process = child.start();
            commands = process.outputWriter(StandardCharsets.UTF_8);
            Thread.ofVirtual().start(() -> {
                try (var output = process.inputReader(StandardCharsets.UTF_8)) {
                    for (String line; (line=output.readLine()) != null;) if (line.startsWith("S3:")) markers.add(line);
                } catch (IOException ignored) { /* EOF/termination is not a valid test observation. */ }
                finally { markers.add("S3:EXIT"); }
            });
            try { assertThat(markers.poll(60, TimeUnit.SECONDS)).isEqualTo("S3:READY"); }
            catch (Throwable startFailure) { close(); throw startFailure; }
        }
        void mustBeUnavailable() throws Exception {
            commands.write("PROBE\n"); commands.flush();
            assertThat(markers.poll(4, TimeUnit.SECONDS)).as("independent instance sees the exclusive trial").isEqualTo("S3:NO_ACCOUNT");
        }
        String ask(String command) throws Exception {
            commands.write(command + "\n"); commands.flush();
            String result = markers.poll(4, TimeUnit.SECONDS); assertThat(result).isNotNull(); return result;
        }
        void crash() throws Exception { process.destroyForcibly(); assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue(); }
        @Override public void close() throws Exception {
            try { commands.close(); }
            finally {
                if (!process.waitFor(8, TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS); }
            }
        }
    }
    @BeforeEach void resetObservation() { calls.set(0); }
    @AfterEach void removeFixtureAccounts() throws Exception {
        loseAuditReceipt.set(false);
        for (UUID id : accounts) call("DELETE", "/api/mail-account/delete?id=" + id, null);
        accounts.clear();
    }

    @Test void bothGatesAreCommittedAndNoDatabaseTransactionIsHeldWhileSmtpAwaitsItsFinalReply() throws Exception {
        var release = new CountDownLatch(1);
        try (var peer = new LoopbackSmtp(identity, true, s -> s.finalReplyGate = release)) {
            UUID account = account(peer.port(), 1);
            var request = request(List.of("a@EXAMPLE.test", " ab@example.test ", "abc@example.test", "axc@example.test",
                    "user@example.test", "abc@EXAMPLE.TEST", "x_y@example.test", "xzy@example.test"), List.of("blind@example.test"));
            var future = sender.sendAsync(request).toCompletableFuture();
            assertThat(peer.dotSeen.await(8, TimeUnit.SECONDS)).isTrue();
            assertThat(future.isDone()).isFalse();
            UUID id;
            try {
                JsonNode queued = page(account).path("records").get(0); id = UUID.fromString(queued.path("id").asString());
                assertThat(queued.path("result").asString()).isEqualTo("EXECUTION_UNCONFIRMED");
                assertThat(queued.path("attemptCount").isNull()).isTrue();
                assertThat(queued.path("recordConfirmed").asBoolean()).isFalse();
                var attempt = detail(id).path("attempts").get(0);
                assertThat(attempt.path("startedAt").isNull()).isTrue();
                assertThat(attempt.path("targets").size()).isEqualTo(8);
                var audits = audit(id);
                assertThat(audits.size()).isOne(); assertThat(audits.get(0).path("sourceIp").asString()).isEqualTo("192.0.2.18");
                assertThat(audits.get(0).path("outcomeCode").asString()).isEqualTo("TRIGGERED");
                // A separate PostgreSQL connection can immediately lock EACH committed gate row, including health/config.
                new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                    jdbc.sql("SELECT m.id FROM freesia.mail_message m JOIN freesia.mail_attempt a ON a.message_id=m.id "
                            + "JOIN freesia.mail_account c ON c.id=a.account_id JOIN freesia.mail_health h ON h.account_id=c.id "
                            + "JOIN freesia.sys_operation_log l ON l.correlation_id=m.id WHERE m.id=:id FOR UPDATE NOWAIT")
                            .param("id", id).query(UUID.class).single();
                    assertThat(jdbc.sql("SELECT purpose FROM freesia.sys_bootstrap WHERE purpose='first-super' FOR UPDATE NOWAIT")
                            .query(String.class).single()).isEqualTo("first-super");
                    assertThat(jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND state='idle in transaction'")
                            .query(Integer.class).single()).isZero();
                });
            } finally { release.countDown(); }
            var sent = future.get(8, TimeUnit.SECONDS); assertThat(sent.result()).isEqualTo(SMTP_ACCEPTED);
            assertThat(sent.auditConfirmed()).isNull(); assertThat(sent.attemptCount()).isOne();
            var detail = detail(id); var targets = detail.path("targets");
            assertThat(targets.valueStream().map(t -> t.path("address").asString()).toList())
                    .containsExactly("a*****a@example.test", "a*****b@example.test", "a*****c@example.test", "a*****c@example.test",
                            "u*****r@example.test", "x*****y@example.test", "x*****y@example.test", "b*****d@example.test");
            var codes = targets.valueStream().map(t -> t.path("code").asString()).toList();
            assertThat(codes).doesNotHaveDuplicates().allMatch(code -> code.matches("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{16}"));
            assertThat(detail.toString()).doesNotContain("blind@example.test", "abc@example.test", "xzy@example.test", "private-content", "192.0.2.18");
            assertThat(jdbc.sql("SELECT masked_address FROM freesia.mail_target WHERE message_id=:id").param("id",id)
                    .query(String.class).list()).contains("x*****y@example.test").doesNotContain("x_y@example.test", "xzy@example.test");
            assertThat(detail.path("attempts").get(0).path("targets")).isEqualTo(targets);
            assertThat(calls.get()).isOne(); peer.await(); assertThat(peer.submissions).isOne();
        }
    }

    @Test void deliversChineseAlternativesWithAttachmentAndInlineCidBytesAndClosesBothSources() throws Exception {
        byte[] attachmentBytes = {0, 1, 13, 10, 46, 127, (byte) 128, (byte) 255};
        byte[] imageBytes = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aN1cAAAAASUVORK5CYII=");
        var attachmentStreams = new ArrayList<AtomicBoolean>();
        var imageStreams = new ArrayList<AtomicBoolean>();
        String html = "<p>你好，张三！</p><p>附件是本月账单，请查收。</p><img src=\"cid:receipt-logo\" alt=\"账单标识\">";
        var request = new MailRequest(MailPurpose.NOTIFICATION, "zh", List.of("one@example.test"), null, null,
                "十二月账单与内嵌标识", null, html, null, List.of(
                MailAttachment.attachment("账单明细.bin", trackedSource(attachmentBytes, attachmentStreams), "application/octet-stream"),
                MailAttachment.inline("receipt-logo", "标识.png", trackedSource(imageBytes, imageStreams), "image/png")), source());
        try (var peer = new LoopbackSmtp(identity, true)) {
            account(peer.port(), 100);
            var result = sender.send(request);
            assertThat(result.result()).isEqualTo(SMTP_ACCEPTED);
            assertThat(result.attemptCount()).isOne();
            assertThat(result.recordConfirmed()).isTrue();
            assertThat(result.auditConfirmed()).isNull();
            assertThat(attachmentStreams).as("all opened attachment streams are closed by the sender")
                    .isNotEmpty().allMatch(AtomicBoolean::get);
            assertThat(imageStreams).as("all opened inline streams are closed by the sender")
                    .isNotEmpty().allMatch(AtomicBoolean::get);
            peer.await();
            assertThat(peer.tlsEstablished && peer.authenticated).isTrue();
            assertThat(peer.submissions).isOne();
            assertThat(peer.recipients).containsExactly("one@example.test");
            assertThat(calls.get()).isOne();

            // Parse the bytes received after SMTP DATA, not an in-memory message from the composer.
            var message = peer.message();
            assertThat(message.getSubject()).isEqualTo("十二月账单与内嵌标识");
            assertThat(message.isMimeType("multipart/mixed")).isTrue();
            var attachments = mimeParts(message, "application/octet-stream");
            assertThat(attachments).hasSize(1);
            var attachment = attachments.getFirst();
            assertThat(attachment.getDisposition()).isEqualTo(Part.ATTACHMENT);
            assertThat(attachment.getFileName()).isEqualTo("账单明细.bin");
            try (var decoded = attachment.getInputStream()) {
                assertThat(decoded.readAllBytes()).containsExactly(attachmentBytes);
            }

            var relatedParts = mimeParts(message, "multipart/related");
            assertThat(relatedParts).hasSize(1);
            var related = relatedParts.getFirst();
            var alternatives = mimeParts(related, "multipart/alternative");
            assertThat(alternatives).hasSize(1);
            assertThat(((Multipart) alternatives.getFirst().getContent()).getCount()).isEqualTo(2);
            var plainParts = mimeParts(alternatives.getFirst(), "text/plain");
            var htmlParts = mimeParts(alternatives.getFirst(), "text/html");
            assertThat(plainParts).hasSize(1); assertThat(htmlParts).hasSize(1);
            String plain = (String) plainParts.getFirst().getContent();
            assertThat(plain.replaceAll("\\s+", " ").strip()).isEqualTo("你好，张三！ 附件是本月账单，请查收。 账单标识");
            assertThat(((String) htmlParts.getFirst().getContent()).stripTrailing()).isEqualTo(html);
            var inlineParts = mimeParts(related, "image/png");
            assertThat(inlineParts).hasSize(1);
            var inline = inlineParts.getFirst();
            assertThat(inline.getDisposition()).isEqualTo(Part.INLINE);
            assertThat(inline.getHeader("Content-ID")).containsExactly("<receipt-logo>");
            try (var decoded = inline.getInputStream()) {
                assertThat(decoded.readAllBytes()).containsExactly(imageBytes);
            }
            var record = detail(result.id());
            assertThat(record.path("result").asString()).isEqualTo("SMTP_ACCEPTED");
            assertThat(record.path("attempts").size()).isOne();
            assertThat(record.toString()).doesNotContain("十二月账单", "张三", "账单明细.bin", "receipt-logo", "one@example.test");
        }
    }

    private static InputStreamSource trackedSource(byte[] bytes, List<AtomicBoolean> openedStreams) {
        return () -> {
            var closed = new AtomicBoolean();
            openedStreams.add(closed);
            return new ByteArrayInputStream(bytes) {
                @Override public void close() throws IOException { super.close(); closed.set(true); }
            };
        };
    }

    private static List<Part> mimeParts(Part root, String type) throws Exception {
        var matches = new ArrayList<Part>();
        if (root.isMimeType(type)) matches.add(root);
        if (root.isMimeType("multipart/*")) {
            var multipart = (Multipart) root.getContent();
            for (int i = 0; i < multipart.getCount(); i++) matches.addAll(mimeParts(multipart.getBodyPart(i), type));
        }
        return matches;
    }

    @Test void oneBudgetAndSameTargetIdentitiesAcrossThePrimaryAndBackup() throws Exception {
        try (var primary = new LoopbackSmtp(identity, true, s -> s.mailReply=421); var backup = new LoopbackSmtp(identity, true)) {
            UUID first = account(primary.port(), 10), second = account(backup.port(), 20);
            MailResult r = sender.send(ordinary());
            assertThat(r.result()).isEqualTo(SMTP_ACCEPTED); assertThat(r.attemptCount()).isEqualTo(2);
            var d = detail(r.id()); var attempts = d.path("attempts"); assertThat(attempts.size()).isEqualTo(2);
            assertThat(attempts.get(0).path("safeReason").asString()).isEqualTo("ACCOUNT_TEMPORARY");
            assertThat(attempts.get(1).path("accountId").asString()).isEqualTo(second.toString());
            assertThat(attempts.get(0).path("targets").get(0).path("code")).isEqualTo(attempts.get(1).path("targets").get(0).path("code"));
            assertThat(page(first).path("total").asInt()).isOne(); assertThat(page(second).path("total").asInt()).isOne();
            assertThat(audit(r.id()).size()).isOne(); assertThat(calls.get()).isEqualTo(2);
        }
    }

    @Test void theThirdSharedAttemptExhaustsTheBudgetWithoutContactingTheFourthAccount() throws Exception {
        try (var firstPeer = new LoopbackSmtp(identity, true, s -> s.mailReply=421);
             var secondPeer = new LoopbackSmtp(identity, true, s -> s.mailReply=421);
             var thirdPeer = new LoopbackSmtp(identity, true, s -> s.mailReply=421);
             var fourthPeer = new LoopbackSmtp(identity, true)) {
            var attempted = List.of(account(firstPeer.port(), 10), account(secondPeer.port(), 20), account(thirdPeer.port(), 30));
            UUID fourth = account(fourthPeer.port(), 40);
            var result = sender.send(ordinary());
            assertThat(result.result()).isEqualTo(NOT_ACCEPTED_TEMPORARY);
            assertThat(result.attemptCount()).isEqualTo(3); assertThat(result.recordConfirmed()).isTrue();
            assertThat(calls.get()).isEqualTo(3);
            var record = detail(result.id()); var attempts = record.path("attempts");
            assertThat(record.path("attemptCount").asInt()).isEqualTo(3);
            assertThat(attempts.valueStream().map(a -> a.path("accountId").asString()).toList())
                    .containsExactlyElementsOf(attempted.stream().map(UUID::toString).toList());
            assertThat(attempts.valueStream().map(a -> a.path("safeReason").asString()).toList())
                    .containsExactly("ACCOUNT_TEMPORARY", "ACCOUNT_TEMPORARY", "ACCOUNT_TEMPORARY");
            var target = attempts.get(0).path("targets").get(0).path("code");
            assertThat(attempts.get(1).path("targets").get(0).path("code")).isEqualTo(target);
            assertThat(attempts.get(2).path("targets").get(0).path("code")).isEqualTo(target);
            assertThat(audit(result.id()).size()).isOne();
            for (var peer : List.of(firstPeer, secondPeer, thirdPeer)) {
                peer.await(); assertThat(peer.connections.get()).isOne();
                assertThat(peer.tlsEstablished && peer.authenticated).isTrue();
                assertThat(peer.dataCommands).isZero();
            }
            assertThat(fourthPeer.connections.get()).isZero(); assertThat(page(fourth).path("total").asInt()).isZero();
        }
    }

    @Test void temporaryRecipientFailureRetriesOnlyTheSameAccountWithinTheBudget() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, 3, (session, s) -> {
                 if (session < 3) s.rcptReplies=List.of(450);
             });
             var backupPeer = new LoopbackSmtp(identity, true)) {
            UUID first = account(peer.port(), 10), backup = account(backupPeer.port(), 20);
            var result = sender.send(ordinary());
            assertThat(result.result()).isEqualTo(SMTP_ACCEPTED);
            assertThat(result.attemptCount()).isEqualTo(3); assertThat(result.recordConfirmed()).isTrue();
            var attempts = detail(result.id()).path("attempts");
            assertThat(attempts.valueStream().map(a -> a.path("accountId").asString()).toList())
                    .containsExactly(first.toString(), first.toString(), first.toString());
            assertThat(attempts.valueStream().map(a -> a.path("safeReason").asString()).toList())
                    .containsExactly("ADDRESS_TEMPORARY", "ADDRESS_TEMPORARY", "ACCEPTED");
            assertThat(attempts.get(0).path("targets").get(0).path("result").asString()).isEqualTo("RCPT_REJECTED");
            assertThat(attempts.get(1).path("targets").get(0).path("result").asString()).isEqualTo("RCPT_REJECTED");
            assertThat(attempts.get(2).path("targets").get(0).path("result").asString()).isEqualTo("SMTP_ACCEPTED");
            assertThat(getAccount(first).path("failCount").asInt()).isZero();
            assertThat(audit(result.id()).size()).isOne(); assertThat(calls.get()).isEqualTo(3);
            peer.await(); assertThat(peer.connections.get()).isEqualTo(3); assertThat(peer.submissions).isOne();
            assertThat(peer.recipients).containsExactly("one@example.test", "one@example.test", "one@example.test");
            assertThat(backupPeer.connections.get()).isZero(); assertThat(page(backup).path("total").asInt()).isZero();
        }
    }

    @Test void verificationCodeTemporaryAccountFailureStillAttemptsOnlyOnce() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, s -> s.mailReply=421);
             var backupPeer = new LoopbackSmtp(identity, true)) {
            UUID first = account(peer.port(), 10), backup = account(backupPeer.port(), 20);
            var request = new MailRequest(MailPurpose.LOGIN_CODE, "en", List.of("one@example.test"), null, null,
                    null, null, null, Map.of("username", "Recipient", "appName", "Freesia", "code", "000042", "validityMinutes", 7),
                    null, source());
            var result = sender.send(request);
            assertThat(result.result()).isEqualTo(NOT_ACCEPTED_TEMPORARY);
            assertThat(result.attemptCount()).isOne(); assertThat(result.recordConfirmed()).isTrue();
            var record = detail(result.id()); assertThat(record.path("purpose").asString()).isEqualTo("LOGIN_CODE");
            assertThat(record.path("attempts").size()).isOne();
            assertThat(record.path("attempts").get(0).path("safeReason").asString()).isEqualTo("ACCOUNT_TEMPORARY");
            assertThat(getAccount(first).path("failCount").asInt()).isOne();
            peer.await(); assertThat(peer.connections.get()).isOne(); assertThat(peer.dataCommands).isZero();
            assertThat(calls.get()).isOne(); assertThat(backupPeer.connections.get()).isZero();
            assertThat(page(backup).path("total").asInt()).isZero();
        }
    }

    @Test void threeRealAccountFailuresAvoidForFiveMinutesAndOnlyNormalAcceptanceHeals() throws Exception {
        var release = new CountDownLatch(1);
        var trialDot = new CountDownLatch(1);
        try (var peer = new LoopbackSmtp(identity, true, 7, (session, s) -> {
            if (session == 1 || session == 2 || session == 4) s.authReply=535;
            if (session == 3 || session == 6) s.rcptReplies=List.of(550);
            if (session == 7) { s.finalReplyGate=release; s.dotSeen=trialDot; }
        })) {
            UUID id = account(peer.port(), 100);
            for (int failure = 1; failure <= 2; failure++) {
                var result = sender.send(ordinary());
                assertThat(result.result()).isEqualTo(NOT_ACCEPTED_PERMANENT); assertThat(result.attemptCount()).isOne();
                assertThat(result.recordConfirmed()).isTrue();
                assertThat(detail(result.id()).path("attempts").get(0).path("safeReason").asString()).isEqualTo("ACCOUNT_PERMANENT");
                var health = getAccount(id);
                assertThat(health.path("failCount").asInt()).isEqualTo(failure);
                assertThat(health.path("healthStatus").asString()).isEqualTo("NORMAL");
                assertThat(health.path("nextRetryTime").isNull()).isTrue();
            }
            var addressFailure = sender.send(ordinary()); // an unrelated address error neither adds nor clears failures
            assertThat(addressFailure.result()).isEqualTo(NOT_ACCEPTED_PERMANENT);
            assertThat(detail(addressFailure.id()).path("attempts").get(0).path("safeReason").asString()).isEqualTo("ADDRESS_PERMANENT");
            assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(2);
            assertThat(getAccount(id).path("nextRetryTime").isNull()).isTrue();

            Instant beforeThird = databaseTime();
            var third = sender.send(ordinary());
            assertThat(third.result()).isEqualTo(NOT_ACCEPTED_PERMANENT); assertThat(third.attemptCount()).isOne();
            Instant afterThird = databaseTime();
            var avoided = getAccount(id); var until = avoided.path("nextRetryTime");
            assertThat(avoided.path("failCount").asInt()).isEqualTo(3);
            assertThat(avoided.path("healthStatus").asString()).isEqualTo("AVOIDED");
            assertThat(Instant.parse(until.asString())).isBetween(beforeThird.plusSeconds(300), afterThird.plusSeconds(300));
            denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary()));
            assertThat(calls.get()).isEqualTo(4);

            var edit = new LinkedHashMap<String, Object>(Map.of("id", id.toString(), "groupId", group.toString(),
                    "name", "S3 retained health", "username", LoopbackSmtp.USER, "fromAddress", "sender@example.test",
                    "host", "127.0.0.1", "port", peer.port(), "sslEnabled", 1, "starttls", 0, "priority", 25));
            call("PUT", "/api/mail-account/update", edit);
            call("PUT", "/api/mail-account/update-enabled?id=" + id + "&enabled=0", null);
            call("PUT", "/api/mail-account/update-enabled?id=" + id + "&enabled=1", null);
            var tested = sender.test(id, "one@example.test", "en", source());
            assertThat(tested.result()).isEqualTo(SMTP_ACCEPTED); assertThat(tested.attemptCount()).isOne();
            assertThat(tested.recordConfirmed()).isTrue(); assertThat(tested.auditConfirmed()).isTrue();
            assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(3);
            assertThat(getAccount(id).path("nextRetryTime")).isEqualTo(until);
            denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary()));
            assertThat(calls.get()).isEqualTo(5);

            // Advance only the deadline in this isolated DB. The count above came exclusively from real SMTP failures.
            jdbc.sql("UPDATE freesia.mail_health SET avoid_until=clock_timestamp()-interval '1 second' WHERE account_id=:id")
                    .param("id", id).update();
            var expired = getAccount(id); var expiredUntil = expired.path("nextRetryTime");
            assertThat(expired.path("healthStatus").asString()).isEqualTo("TRIAL");
            assertThat(expired.path("failCount").asInt()).isEqualTo(3); assertThat(calls.get()).isEqualTo(5);
            var rejectedTrial = sender.send(ordinary());
            assertThat(rejectedTrial.result()).isEqualTo(NOT_ACCEPTED_PERMANENT); assertThat(rejectedTrial.attemptCount()).isOne();
            assertThat(detail(rejectedTrial.id()).path("attempts").get(0).path("safeReason").asString()).isEqualTo("ADDRESS_PERMANENT");
            assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(3);
            assertThat(getAccount(id).path("nextRetryTime")).isEqualTo(expiredUntil);
            var recovery = sender.sendAsync(ordinary()).toCompletableFuture();
            try {
                assertThat(trialDot.await(8, TimeUnit.SECONDS)).isTrue();
                assertThat(recovery.isDone()).isFalse();
                assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(3);
                assertThat(getAccount(id).path("healthStatus").asString()).isEqualTo("TRIAL");
            } finally { release.countDown(); }
            var accepted = recovery.get(8, TimeUnit.SECONDS);
            assertThat(accepted.result()).isEqualTo(SMTP_ACCEPTED); assertThat(accepted.attemptCount()).isOne();
            assertThat(accepted.recordConfirmed()).isTrue();
            var healed = getAccount(id);
            assertThat(healed.path("failCount").asInt()).isZero();
            assertThat(healed.path("nextRetryTime").isNull()).isTrue();
            assertThat(healed.path("healthStatus").asString()).isEqualTo("NORMAL");
            peer.await(); assertThat(peer.connections.get()).isEqualTo(7); assertThat(calls.get()).isEqualTo(7);
            assertThat(peer.submissions).isEqualTo(2);
        } finally { release.countDown(); }
    }

    @Test void disabledGroupIsExcludedButSpecifiedTestStillUsesItExactlyOnce() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, s -> s.mailReply=421);
             var backupPeer = new LoopbackSmtp(identity, true)) {
            UUID id = account(peer.port(), 10), backup = account(backupPeer.port(), 20);
            call("PUT", "/api/mail-group/update-enabled?id=" + group + "&active=0", null);
            try {
                denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary()));
                assertThat(calls.get()).isZero(); assertThat(peer.connections.get()).isZero();
                call("PUT", "/api/mail-account/update-enabled?id=" + id + "&enabled=0", null);
                var result = sender.test(id, "one@example.test", "en", source());
                assertThat(result.result()).isEqualTo(NOT_ACCEPTED_TEMPORARY); assertThat(result.attemptCount()).isOne();
                assertThat(result.recordConfirmed()).isTrue(); assertThat(result.auditConfirmed()).isTrue();
                assertThat(getAccount(id).path("failCount").asInt()).isZero();
                assertThat(getAccount(id).path("enabled").asInt()).isZero();
                assertThat(call("GET", "/api/mail-group/get?id=" + group, null).path("active").asInt()).isZero();
                var record = detail(result.id()); assertThat(record.path("attempts").size()).isOne();
                assertThat(record.path("attempts").get(0).path("accountId").asString()).isEqualTo(id.toString());
                peer.await(); assertThat(peer.connections.get()).isOne(); assertThat(calls.get()).isOne();
                assertThat(backupPeer.connections.get()).isZero(); assertThat(page(backup).path("total").asInt()).isZero();
            } finally { call("PUT", "/api/mail-group/update-enabled?id=" + group + "&active=1", null); }
        }
    }

    @Test void equalPriorityAlwaysUsesTheAccountCreatedFirst() throws Exception {
        try (var olderPeer = new LoopbackSmtp(identity, true, 2, (session, s) -> {});
             var newerPeer = new LoopbackSmtp(identity, true)) {
            UUID older = account(olderPeer.port(), 100), newer = account(newerPeer.port(), 100);
            assertThat(Instant.parse(getAccount(older).path("createTime").asString()))
                    .isBefore(Instant.parse(getAccount(newer).path("createTime").asString()));
            for (int send = 0; send < 2; send++) {
                var result = sender.send(ordinary());
                assertThat(result.result()).isEqualTo(SMTP_ACCEPTED); assertThat(result.attemptCount()).isOne();
                assertThat(detail(result.id()).path("attempts").get(0).path("accountId").asString()).isEqualTo(older.toString());
            }
            olderPeer.await(); assertThat(olderPeer.connections.get()).isEqualTo(2); assertThat(olderPeer.submissions).isEqualTo(2);
            assertThat(calls.get()).isEqualTo(2); assertThat(newerPeer.connections.get()).isZero();
            assertThat(page(newer).path("total").asInt()).isZero();
        }
    }

    @Test void reusingTheSameRequestAllocatesANewTargetCodeForEachLogicalMessage() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, 2, (session, script) -> {})) {
            UUID id = account(peer.port(), 100);
            MailRequest sameRequest = ordinary();
            var first = sender.send(sameRequest);
            var firstRecord = detail(first.id());
            var second = sender.send(sameRequest);
            var secondRecord = detail(second.id());
            assertThat(first.id()).isNotEqualTo(second.id());
            for (var result : List.of(first, second)) {
                assertThat(result.result()).isEqualTo(SMTP_ACCEPTED);
                assertThat(result.attemptCount()).isOne(); assertThat(result.recordConfirmed()).isTrue();
            }
            assertThat(firstRecord.path("targets").size()).isOne();
            assertThat(secondRecord.path("targets").size()).isOne();
            var firstTarget = firstRecord.path("targets").get(0);
            var secondTarget = secondRecord.path("targets").get(0);
            assertThat(firstTarget.path("address").asString()).isEqualTo("o*****e@example.test");
            assertThat(secondTarget.path("address")).isEqualTo(firstTarget.path("address"));
            assertThat(secondTarget.path("role")).isEqualTo(firstTarget.path("role"));
            assertThat(firstTarget.path("code").asString()).matches("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{16}");
            assertThat(secondTarget.path("code").asString()).matches("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{16}");
            assertThat(secondTarget.path("code")).isNotEqualTo(firstTarget.path("code"));
            // A pre-change row must display identically in the page, detail and individual attempts.
            jdbc.sql("UPDATE freesia.mail_target SET masked_address='o_e@example.test' WHERE message_id=:id")
                    .param("id", first.id()).update();
            assertThat(detail(first.id())).isEqualTo(firstRecord);
            assertThat(detail(second.id())).isEqualTo(secondRecord);
            var records = page(id);
            assertThat(records.path("total").asInt()).isEqualTo(2);
            assertThat(records.path("records").valueStream().map(row -> row.path("targets").get(0).path("address").asString()))
                    .containsExactly("o*****e@example.test", "o*****e@example.test");
            peer.await(); assertThat(peer.connections.get()).isEqualTo(2); assertThat(peer.submissions).isEqualTo(2);
            assertThat(peer.recipients).containsExactly("one@example.test", "one@example.test");
            assertThat(calls.get()).isEqualTo(2);
        }
    }

    @Test void movingGroupsAndTogglingTheGroupPreservesRealFailuresAndTheOriginalAvoidance() throws Exception {
        UUID destination = UUID.fromString(call("POST", "/api/mail-group/create",
                Map.of("name", "S3 destination " + UUID.randomUUID())).asString());
        try (var peer = new LoopbackSmtp(identity, true, 3, (session, script) -> script.authReply = 535)) {
            UUID id = account(peer.port(), 100);
            var input = new LinkedHashMap<String, Object>(Map.of("id", id.toString(), "groupId", destination.toString(),
                    "name", "S3 group health", "username", LoopbackSmtp.USER, "fromAddress", "sender@example.test",
                    "host", "127.0.0.1", "port", peer.port(), "sslEnabled", 1, "starttls", 0, "priority", 100));
            for (int count = 1; count <= 3; count++) {
                var failed = sender.send(ordinary());
                assertThat(failed.result()).isEqualTo(NOT_ACCEPTED_PERMANENT);
                assertThat(failed.attemptCount()).isOne(); assertThat(failed.recordConfirmed()).isTrue();
                assertThat(detail(failed.id()).path("attempts").get(0).path("safeReason").asString())
                        .isEqualTo("ACCOUNT_PERMANENT");
                assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(count);
                if (count == 1) {
                    // Move real, nonzero health to another group before avoidance begins.
                    call("PUT", "/api/mail-account/update", input);
                    assertThat(getAccount(id).path("groupId").asString()).isEqualTo(destination.toString());
                    assertThat(getAccount(id).path("failCount").asInt()).isOne();
                    for (int enabled : List.of(0, 1)) {
                        call("PUT", "/api/mail-group/update-enabled?id=" + destination + "&active=" + enabled, null);
                        assertThat(getAccount(id).path("failCount").asInt()).isOne();
                        assertThat(getAccount(id).path("nextRetryTime").isNull()).isTrue();
                        assertThat(getAccount(id).path("healthStatus").asString()).isEqualTo("NORMAL");
                        if (enabled == 0) denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary()));
                        assertThat(calls.get()).isOne();
                    }
                }
            }
            var avoided = getAccount(id);
            var originalDeadline = avoided.path("nextRetryTime");
            assertThat(originalDeadline.isNull()).isFalse();
            assertThat(avoided.path("healthStatus").asString()).isEqualTo("AVOIDED");
            input.put("groupId", group.toString());
            call("PUT", "/api/mail-account/update", input);
            assertThat(getAccount(id).path("groupId").asString()).isEqualTo(group.toString());
            for (int enabled : List.of(0, 1)) {
                call("PUT", "/api/mail-group/update-enabled?id=" + group + "&active=" + enabled, null);
                var retained = getAccount(id);
                assertThat(retained.path("failCount").asInt()).isEqualTo(3);
                assertThat(retained.path("nextRetryTime")).isEqualTo(originalDeadline);
                assertThat(retained.path("healthStatus").asString()).isEqualTo("AVOIDED");
                denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary()));
                assertThat(calls.get()).isEqualTo(3);
            }
            peer.await(); assertThat(peer.connections.get()).isEqualTo(3); assertThat(peer.submissions).isZero();
        } finally {
            call("PUT", "/api/mail-group/update-enabled?id=" + group + "&active=1", null);
            for (UUID id : List.copyOf(accounts)) {
                call("DELETE", "/api/mail-account/delete?id=" + id, null);
                accounts.remove(id);
            }
            call("DELETE", "/api/mail-group/delete?id=" + destination, null);
        }
    }

    @Test void lateResultsFromTheSameConfigurationCannotHealOrExtendAnAlreadyStartedAvoidance() throws Exception {
        var releaseAccepted = new CountDownLatch(1);
        var releaseRejected = new CountDownLatch(1);
        try (var acceptedPeer = new LoopbackSmtp(identity, true, s -> s.finalReplyGate = releaseAccepted);
             var rejectedPeer = new LoopbackSmtp(identity, true, s -> {
                 s.finalReplyGate = releaseRejected; s.finalReply = "421 Unavailable";
             });
             var failures = new LoopbackSmtp(identity, true, 3, (session, s) -> s.authReply = 535);
             var route = new ConcurrentSmtpRoute(acceptedPeer.port(), rejectedPeer.port(),
                     failures.port(), failures.port(), failures.port())) {
            UUID id = account(route.port(), 100);
            var originalConfiguration = getAccount(id);
            // The configured account/endpoint is never edited. The route only forwards TLS bytes.
            var lateAccepted = sender.sendAsync(ordinary()).toCompletableFuture();
            assertThat(acceptedPeer.dotSeen.await(8, TimeUnit.SECONDS)).isTrue();
            var lateRejected = sender.sendAsync(ordinary()).toCompletableFuture();
            assertThat(rejectedPeer.dotSeen.await(8, TimeUnit.SECONDS)).isTrue();
            try {
                assertThat(lateAccepted.isDone()).isFalse(); assertThat(lateRejected.isDone()).isFalse();
                for (int count = 1; count <= 3; count++) {
                    var failed = sender.send(ordinary());
                    assertThat(failed.result()).isEqualTo(NOT_ACCEPTED_PERMANENT);
                    assertThat(failed.attemptCount()).isOne(); assertThat(failed.recordConfirmed()).isTrue();
                    assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(count);
                }
                failures.await();
                var avoided = getAccount(id);
                var deadline = avoided.path("nextRetryTime");
                assertThat(deadline.isNull()).isFalse();
                assertThat(avoided.path("healthStatus").asString()).isEqualTo("AVOIDED");
                assertThat(avoided.path("updateTime")).isEqualTo(originalConfiguration.path("updateTime"));
                assertThat(avoided.path("port")).isEqualTo(originalConfiguration.path("port"));
                assertThat(route.acceptedConnections()).isEqualTo(5);

                releaseAccepted.countDown();
                var accepted = lateAccepted.get(8, TimeUnit.SECONDS);
                assertThat(accepted.result()).isEqualTo(SMTP_ACCEPTED);
                assertThat(accepted.attemptCount()).isOne(); assertThat(accepted.recordConfirmed()).isTrue();
                assertThat(getAccount(id)).isEqualTo(avoided);
                assertThat(lateRejected.isDone()).isFalse();

                releaseRejected.countDown();
                var rejected = lateRejected.get(8, TimeUnit.SECONDS);
                assertThat(rejected.result()).isEqualTo(NOT_ACCEPTED_TEMPORARY);
                assertThat(rejected.attemptCount()).isOne(); assertThat(rejected.recordConfirmed()).isTrue();
                assertThat(getAccount(id)).isEqualTo(avoided);
                assertThat(getAccount(id).path("nextRetryTime")).isEqualTo(deadline);
                for (var result : List.of(accepted, rejected)) {
                    var record = detail(result.id());
                    assertThat(record.path("result").asString()).isEqualTo(result.result().name());
                    assertThat(record.path("attemptCount").asInt()).isOne();
                    assertThat(record.path("attempts").size()).isOne();
                    assertThat(record.path("attempts").get(0).path("accountId").asString()).isEqualTo(id.toString());
                    assertThat(audit(result.id()).size()).isOne();
                }
                assertThat(detail(rejected.id()).path("attempts").get(0).path("safeReason").asString())
                        .isEqualTo("ACCOUNT_TEMPORARY");
                var history = page(id).path("records");
                assertThat(page(id).path("total").asInt()).isEqualTo(5);
                assertThat(history.valueStream().map(r -> r.path("result").asString()).toList())
                        .containsExactlyInAnyOrder("SMTP_ACCEPTED", "NOT_ACCEPTED_TEMPORARY",
                                "NOT_ACCEPTED_PERMANENT", "NOT_ACCEPTED_PERMANENT", "NOT_ACCEPTED_PERMANENT");
                assertThat(calls.get()).isEqualTo(5);
                acceptedPeer.await(); rejectedPeer.await(); route.await();
                assertThat(acceptedPeer.submissions).isOne(); assertThat(rejectedPeer.submissions).isOne();
                assertThat(failures.submissions).isZero();
            } finally {
                releaseAccepted.countDown(); releaseRejected.countDown();
                CompletableFuture.allOf(lateAccepted, lateRejected).get(12, TimeUnit.SECONDS);
            }
        } finally { releaseAccepted.countDown(); releaseRejected.countDown(); }
    }

    @Test void oneHundredDistinctTargetsPreserveLocalAliasesAndHideEveryBlindCopyAtTheSenderBoundary() throws Exception {
        var to = new ArrayList<>(List.of("Case@EXAMPLE.test", "case@example.test", "dot.name@example.test",
                "dotname@example.test", "name+tag@example.test", "name@example.test", "ascii@xn--fsqu00a.test"));
        for (int i = 0; i < 89; i++) to.add("target" + i + "@example.test");
        var cc = List.of("copy-one@example.test", "copy-two@example.test");
        var bcc = List.of("blind-one@example.test", "blind-two@example.test");
        assertThat(to.size() + cc.size() + bcc.size()).isEqualTo(100);
        var expectedTo = new ArrayList<>(to); expectedTo.set(0, "Case@example.test");
        var envelope = new ArrayList<>(expectedTo); envelope.addAll(cc); envelope.addAll(bcc);
        try (var peer = new LoopbackSmtp(identity, true)) {
            account(peer.port(), 100);
            var result = sender.send(new MailRequest(MailPurpose.NOTIFICATION, "en", to, cc, bcc,
                    "private-subject", "private-content", null, null, null, source()));
            assertThat(result.result()).isEqualTo(SMTP_ACCEPTED); assertThat(result.attemptCount()).isOne();
            assertThat(result.recordConfirmed()).isTrue();
            peer.await(); assertThat(peer.connections.get()).isOne(); assertThat(peer.submissions).isOne();
            assertThat(calls.get()).isOne(); assertThat(peer.recipients).containsExactlyElementsOf(envelope);
            var message = peer.message();
            assertThat(Arrays.stream(message.getRecipients(Message.RecipientType.TO)).map(Object::toString).toList())
                    .containsExactlyElementsOf(expectedTo);
            assertThat(Arrays.stream(message.getRecipients(Message.RecipientType.CC)).map(Object::toString).toList())
                    .containsExactlyElementsOf(cc);
            assertThat(message.getHeader("Bcc")).isNull(); assertThat(message.getRecipients(Message.RecipientType.BCC)).isNull();
            assertThat(peer.wireMessage()).doesNotContain("blind-one@example.test", "blind-two@example.test");
            var record = detail(result.id());
            assertThat(record.path("targets").size()).isEqualTo(100);
            assertThat(record.path("attempts").get(0).path("targets")).isEqualTo(record.path("targets"));
            assertThat(record.path("targets").valueStream().map(t -> t.path("code").asString()).toList()).doesNotHaveDuplicates();
        }
    }

    @Test void lostFinalReplyIsNeverReplayedAndAnEndedUnknownTrialIsAvoidedAgain() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, s -> s.finalReply=null)) {
            UUID id = account(peer.port(), 100); due(id);
            var sent = sender.send(ordinary());
            assertThat(sent.result()).isEqualTo(ACCEPTANCE_UNKNOWN); assertThat(sent.attemptCount()).isOne();
            assertThat(sent.recordConfirmed()).isTrue();
            assertThat(detail(sent.id()).path("attempts").get(0).path("targets").get(0).path("result").asString())
                    .isEqualTo("ACCEPTANCE_UNKNOWN");
            denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary())); assertThat(calls.get()).isOne();
            assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(3);
        }
    }

    @Test void contradictoryFinalRepliesStayUnknownAtTheSenderBoundaryAndNeverUseTheBackup() throws Exception {
        for (String finalReply : List.of("451-Processing\r\n250 Finished", "250-Processing\r\n451 Rejected",
                "451-Processing\r\n451-More", "451\tMalformed")) {
            calls.set(0);
            try (var peer = new LoopbackSmtp(identity, true, s -> {
                s.finalReply = finalReply; s.closeAfterFinalReply = true;
            })) {
                UUID primary = account(peer.port(), 1), backup = account(9, 2);
                try {
                    var result = sender.send(ordinary());
                    assertThat(result.result()).as(finalReply).isEqualTo(ACCEPTANCE_UNKNOWN);
                    assertThat(result.attemptCount()).isOne(); assertThat(result.recordConfirmed()).isTrue();
                    assertThat(result.auditConfirmed()).isNull();
                    assertThat(calls.get()).isOne();
                    peer.await(); assertThat(peer.submissions).isOne();
                    var record = detail(result.id());
                    assertThat(record.path("result").asString()).isEqualTo("ACCEPTANCE_UNKNOWN");
                    assertThat(record.path("attempts").size()).isOne();
                    assertThat(record.path("attempts").get(0).path("safeReason").asString()).isEqualTo("TRANSPORT_UNKNOWN");
                    assertThat(record.path("targets").get(0).path("result").asString()).isEqualTo("ACCEPTANCE_UNKNOWN");
                    assertThat(page(backup).path("total").asInt()).isZero();
                    var observations = audit(result.id());
                    assertThat(observations.size()).isOne();
                    assertThat(observations.get(0).path("outcomeCode").asString()).isEqualTo("TRIGGERED");
                    assertThat(getAccount(primary).path("failCount").asInt()).isZero();
                } finally {
                    call("PUT", "/api/mail-account/update-enabled?id=" + primary + "&enabled=0", null);
                    call("PUT", "/api/mail-account/update-enabled?id=" + backup + "&enabled=0", null);
                }
            }
        }
    }

    @Test void anotherInstanceCannotClaimAnExpiredButStillRunningTrialAndStaleSuccessCannotHealNewConfiguration() throws Exception {
        // Two boot instances with independent senders, pools and execution owners; one PG/Valkey pair.
        try (var other = new OtherInstance()) {
            var release = new CountDownLatch(1);
            try (var peer = new LoopbackSmtp(identity, true, s -> s.finalReplyGate=release)) {
                UUID id = account(peer.port(), 100); due(id);
                var original = sender.sendAsync(ordinary()).toCompletableFuture();
                assertThat(peer.dotSeen.await(8, TimeUnit.SECONDS)).isTrue();
                try {
                    execute("UPDATE freesia.mail_health SET trial_started_at=clock_timestamp()-interval '2 days' WHERE trial_id IS NOT NULL");
                    other.mustBeUnavailable();
                    call("PUT", "/api/mail-account/update-enabled?id=" + id + "&enabled=0", null);
                    call("PUT", "/api/mail-account/update-enabled?id=" + id + "&enabled=1", null);
                    other.mustBeUnavailable();
                } finally { release.countDown(); }
                assertThat(original.get(8, TimeUnit.SECONDS).result()).isEqualTo(SMTP_ACCEPTED);
                assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(3);
                assertThat(calls.get()).isOne();
            }
        }
    }

    @Test void overloadedQueueRejectsImmediatelyAndGracefulStopUsesOneRealThirtySecondBudget() throws Exception {
        // Delay the external result after a *real* SMTP acceptance. Work is in flight, but its
        // owner cannot claim a reliable receipt until the adapter returns. The deadline is not sped up.
        try (var owner = new OtherInstance(true);
             var first = new LoopbackSmtp(identity, true); var second = new LoopbackSmtp(identity, true)) {
            assertThat(owner.ask("HOLD_RESULTS")).isEqualTo("S3:HOLDING");
            UUID a=account(first.port(),1), b=account(second.port(),2); due(a); due(b);
            assertThat(owner.ask("SUBMIT")).isEqualTo("S3:ADMITTED");
            assertThat(first.dotSeen.await(4,TimeUnit.SECONDS)).isTrue();
            assertThat(owner.ask("SUBMIT")).isEqualTo("S3:ADMITTED");
            assertThat(second.dotSeen.await(4,TimeUnit.SECONDS)).isTrue();
            first.await(); second.await();
            UUID firstId = UUID.fromString(page(a).path("records").get(0).path("id").asString());
            UUID secondId = UUID.fromString(page(b).path("records").get(0).path("id").asString());
            var firstBeforeStop = detail(firstId);
            var secondBeforeStop = detail(secondId);
            for(int i=0;i<8;i++) assertThat(owner.ask("SUBMIT")).isEqualTo("S3:ADMITTED");
            assertThat(owner.ask("SUBMIT")).isEqualTo("S3:QUEUE_FULL"); // ask times out in 4 s; never waits for a slot
            var queued=call("GET","/api/mail-record/page?result=QUEUED&size=100",null).path("records");
            assertThat(queued.size()).isEqualTo(8);
            long started=System.nanoTime(); assertThat(owner.ask("STOP")).isEqualTo("S3:STOPPING");
            assertThat(owner.markers.poll(45,TimeUnit.SECONDS)).isEqualTo("S3:STOPPED");
            assertThat(Duration.ofNanos(System.nanoTime()-started).toMillis()).isBetween(29_000L,42_000L);
            assertThat(owner.ask("SUBMIT")).isEqualTo("S3:QUEUE_FULL");
            assertThat(owner.ask("CONNECTIONS")).isEqualTo("S3:CALLS:2");
            assertThat(detail(firstId)).isEqualTo(firstBeforeStop);
            assertThat(detail(secondId)).isEqualTo(secondBeforeStop);
            assertThat(getAccount(a).path("healthStatus").asString()).isEqualTo("TRIAL");
            assertThat(getAccount(b).path("healthStatus").asString()).isEqualTo("TRIAL");
            for(var row:queued){
                UUID id=UUID.fromString(row.path("id").asString());
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5); JsonNode d;
                do { d=detail(id); if(d.path("result").asString().equals("INTERRUPTED")) break; Thread.sleep(20); }
                while(System.nanoTime()<until);
                assertThat(d.path("result").asString()).isEqualTo("INTERRUPTED");
                assertThat(d.path("attemptCount").asInt()).isZero(); assertThat(d.path("attempts").size()).isZero();
                assertThat(d.path("targets").get(0).path("result").asString()).isEqualTo("NOT_ATTEMPTED");
                assertThat(d.path("recordConfirmed").asBoolean()).isTrue();
            }
            assertThat(owner.ask("RELEASE_RESULTS")).isEqualTo("S3:RELEASED");
            for (UUID id : List.of(firstId, secondId)) {
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                JsonNode d;
                do {
                    d = detail(id);
                    if (d.path("result").asString().equals("SMTP_ACCEPTED")) break;
                    Thread.sleep(20);
                } while (System.nanoTime() < until);
                assertThat(d.path("result").asString()).isEqualTo("SMTP_ACCEPTED");
                assertThat(d.path("attemptCount").asInt()).isOne();
                assertThat(d.path("recordConfirmed").asBoolean()).isTrue();
                assertThat(d.path("finishedAt").isNull()).isFalse();
                assertThat(d.path("targets").get(0).path("result").asString()).isEqualTo("SMTP_ACCEPTED");
            }
            assertThat(owner.ask("CONNECTIONS")).isEqualTo("S3:CALLS:2");
            assertThat(getAccount(a).path("healthStatus").asString()).isEqualTo("NORMAL");
            assertThat(getAccount(b).path("healthStatus").asString()).isEqualTo("NORMAL");
        }
    }

    @Test void exitOfTheOwningJvmAloneDistinguishesQueuedFromPossiblySentAndNeverReplaysEither() throws Exception {
        var release = new CountDownLatch(1);
        try (var owner = new OtherInstance(true);
             var knownPeer = new LoopbackSmtp(identity, true);
             var trialPeer = new LoopbackSmtp(identity, true, s -> { s.finalReplyGate=release; s.finalReply=null; });
             var stalePeer = new LoopbackSmtp(identity, true, s -> { s.finalReplyGate=release; s.finalReply=null; })) {
            UUID knownAccount=account(knownPeer.port(),0);
            UUID known=UUID.fromString(owner.ask("SEND").substring("S3:RESULT:".length()));
            call("PUT", "/api/mail-account/update-enabled?id=" + knownAccount + "&enabled=0", null);
            var knownBefore=detail(known);
            UUID current=account(trialPeer.port(),10), stale=account(stalePeer.port(),20); due(current); due(stale);
            assertThat(owner.ask("SUBMIT")).isEqualTo("S3:ADMITTED"); assertThat(trialPeer.dotSeen.await(4,TimeUnit.SECONDS)).isTrue();
            assertThat(owner.ask("SUBMIT")).isEqualTo("S3:ADMITTED"); assertThat(stalePeer.dotSeen.await(4,TimeUnit.SECONDS)).isTrue();
            UUID first=UUID.fromString(page(current).path("records").get(0).path("id").asString());
            UUID second=UUID.fromString(page(stale).path("records").get(0).path("id").asString());
            assertThat(owner.ask("SUBMIT")).isEqualTo("S3:ADMITTED"); // both real executors still at the final SMTP barrier
            var queued=call("GET","/api/mail-record/page?result=QUEUED&size=1",null).path("records").get(0);
            UUID queuedId=UUID.fromString(queued.path("id").asString());
            try {
                call("PUT", "/api/mail-account/update-enabled?id=" + stale + "&enabled=0", null);
                var oldAvoid=getAccount(stale).path("nextRetryTime");
                denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary())); // scan sees a live OS owner, does nothing
                assertThat(detail(first).path("result").asString()).isEqualTo("EXECUTION_UNCONFIRMED");
                assertThat(detail(queuedId).path("result").asString()).isEqualTo("QUEUED");
                assertThat(owner.ask("CONNECTIONS")).isEqualTo("S3:CALLS:3"); owner.crash(); release.countDown();
                assertThat(detail(first).path("finishedAt").isNull()).isTrue(); // observation is read-only
                // PostgreSQL can still hold the original result transaction after the JVM exits.
                // Neither a locked latest attempt nor a locked summary is authority to overwrite it.
                try (var resolving = database.getConnection()) {
                    resolving.setAutoCommit(false);
                    try (var attemptLock = resolving.prepareStatement("SELECT id FROM freesia.mail_attempt WHERE message_id=? FOR UPDATE");
                         var summaryLock = resolving.prepareStatement("SELECT id FROM freesia.mail_message WHERE id=? FOR UPDATE")) {
                        attemptLock.setObject(1, first); attemptLock.executeQuery().close();
                        summaryLock.setObject(1, second); summaryLock.executeQuery().close();
                        try (var probe = Executors.newVirtualThreadPerTaskExecutor()) {
                            probe.submit(() -> denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary())))
                                    .get(3, TimeUnit.SECONDS);
                        }
                        assertThat(detail(first).path("result").asString()).isEqualTo("EXECUTION_UNCONFIRMED");
                        assertThat(detail(second).path("result").asString()).isEqualTo("EXECUTION_UNCONFIRMED");
                        assertThat(getAccount(current).path("healthStatus").asString()).isEqualTo("TRIAL");
                        assertThat(calls.get()).isZero();
                    } finally { resolving.rollback(); }
                }
                denied(MailErrorCode.NO_ACCOUNT, () -> sender.send(ordinary())); // only the *new* submission is audited
                for (UUID attempted: List.of(first,second)) {
                    var d=detail(attempted); assertThat(d.path("result").asString()).isEqualTo("INTERRUPTED");
                    assertThat(d.path("attemptCount").isNull()).isTrue(); assertThat(d.path("finishedAt").isNull()).isFalse();
                    var a=d.path("attempts").get(0); assertThat(a.path("startedAt").isNull()).isTrue();
                    assertThat(a.path("safeReason").asString()).isEqualTo("TRANSPORT_UNKNOWN");
                    assertThat(a.path("targets").get(0).path("result").asString()).isEqualTo("ACCEPTANCE_UNKNOWN");
                }
                var never=detail(queuedId); assertThat(never.path("result").asString()).isEqualTo("INTERRUPTED");
                assertThat(never.path("attemptCount").asInt()).isZero(); assertThat(never.path("attempts").size()).isZero();
                assertThat(never.path("targets").get(0).path("result").asString()).isEqualTo("NOT_ATTEMPTED");
                assertThat(detail(known)).isEqualTo(knownBefore);
                assertThat(getAccount(current).path("healthStatus").asString()).isEqualTo("AVOIDED");
                var until=java.time.Instant.parse(getAccount(current).path("nextRetryTime").asString());
                assertThat(Duration.between(java.time.Instant.now(),until).toSeconds()).isBetween(285L,300L);
                assertThat(getAccount(stale).path("nextRetryTime")).isEqualTo(oldAvoid);
                assertThat(calls.get()).isZero(); // no replay/testResult auditing or attempts by observer
                assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_operation_log WHERE correlation_id IN (:ids)")
                        .param("ids",List.of(known,first,second,queuedId)).query(Integer.class).single()).isEqualTo(4);
            } finally { release.countDown(); }
        }
    }

    @Test void anUnconfirmedAuditCommitOrAFailedPreparationCommitPreventsAnyTransportCall() throws Exception {
        account(9, 100); loseAuditReceipt.set(true);
        denied(MailErrorCode.PERSISTENCE_UNCONFIRMED, () -> sender.sendAsync(ordinary()));
        assertThat(calls.get()).isZero();
        // Deferred failure occurs at COMMIT, after PostgreSQL has already returned the generated attempt UUID.
        execute("CREATE FUNCTION freesia.s3_gate() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture gate'; END $$");
        execute("CREATE CONSTRAINT TRIGGER s3_gate AFTER INSERT ON freesia.mail_attempt DEFERRABLE INITIALLY DEFERRED "
                + "FOR EACH ROW EXECUTE FUNCTION freesia.s3_gate()");
        try {
            var stage = sender.sendAsync(ordinary()); // admission really occurred before this async gate failure
            assertThatThrownBy(() -> stage.toCompletableFuture().get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class)
                    .satisfies(e -> assertThat(((ApiException)e.getCause()).errorCode()).isEqualTo(MailErrorCode.PERSISTENCE_UNCONFIRMED));
            var row = call("GET", "/api/mail-record/page?purpose=NOTIFICATION&size=1", null).path("records").get(0);
            assertThat(row.path("acceptance").asString()).isEqualTo("ACCEPTED");
            assertThat(row.path("result").asString()).isEqualTo("NOT_ATTEMPTED");
            assertThat(row.path("attemptCount").asInt()).isZero(); assertThat(row.path("recordConfirmed").asBoolean()).isTrue();
            assertThat(row.path("finishedAt").isNull()).isFalse();
            var d = detail(UUID.fromString(row.path("id").asString())); assertThat(d.path("attempts").size()).isZero();
            assertThat(d.path("targets").get(0).path("result").asString()).isEqualTo("NOT_ATTEMPTED");
        } finally { execute("DROP TRIGGER s3_gate ON freesia.mail_attempt"); execute("DROP FUNCTION freesia.s3_gate()"); }
        assertThat(calls.get()).isZero();
    }

    @Test void rollbackOfTheBackupGateKeepsThePreviousSmtpResultAndDoesNotReplayIt() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, s -> s.mailReply=421)) {
            UUID first = account(peer.port(), 10), backup = account(9, 20);
            execute("CREATE FUNCTION freesia.s3_retry_gate() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture gate'; END $$");
            execute("CREATE CONSTRAINT TRIGGER s3_retry_gate AFTER INSERT ON freesia.mail_attempt DEFERRABLE INITIALLY DEFERRED "
                    + "FOR EACH ROW WHEN (NEW.account_id='" + backup + "'::uuid) EXECUTE FUNCTION freesia.s3_retry_gate()");
            try {
                var r = sender.sendAsync(ordinary()).toCompletableFuture().get(8, TimeUnit.SECONDS);
                assertThat(r.result()).isEqualTo(NOT_ACCEPTED_TEMPORARY); assertThat(r.recordConfirmed()).isTrue();
                assertThat(r.attemptCount()).isOne(); assertThat(calls.get()).isOne();
                var d = detail(r.id()); assertThat(d.path("result").asString()).isEqualTo("NOT_ACCEPTED_TEMPORARY");
                assertThat(d.path("attemptCount").asInt()).isOne(); assertThat(d.path("attempts").size()).isOne();
                var previous = d.path("attempts").get(0);
                assertThat(previous.path("accountId").asString()).isEqualTo(first.toString());
                assertThat(d.path("targets")).isEqualTo(previous.path("targets"));
                assertThat(d.path("finishedAt")).isEqualTo(previous.path("finishedAt"));
                assertThat(page(backup).path("total").asInt()).isZero(); assertThat(audit(r.id()).size()).isOne();
            } finally { execute("DROP TRIGGER s3_retry_gate ON freesia.mail_attempt"); execute("DROP FUNCTION freesia.s3_retry_gate()"); }
        }
    }

    @Test void selectionWaitsForAnInFlightConfigurationWriteThenUsesTheNewPrimary() throws Exception {
        // While the higher-priority account is still disabled, pause its real HTTP enable after acquiring the
        // exclusive grant lock. An unordered read-before-lock selector could submit to the old primary here.
        try (var peer = new LoopbackSmtp(identity, true)) {
            UUID old = account(9, 100), preferred = account(peer.port(), 0);
            String enable = "/api/mail-account/update-enabled?id=" + preferred + "&enabled=";
            call("PUT", enable + "0", null);
            execute("CREATE FUNCTION freesia.s3_enable() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                    + "PERFORM pg_advisory_xact_lock(904602); RETURN NEW; END $$");
            execute("CREATE TRIGGER s3_enable BEFORE UPDATE OF enabled ON freesia.mail_account FOR EACH ROW "
                    + "WHEN (NEW.enabled) EXECUTE FUNCTION freesia.s3_enable()");
            try (var blocker = database.getConnection()) {
                blocker.setAutoCommit(false);
                try (var lock = blocker.createStatement()) { lock.execute("SELECT pg_advisory_xact_lock(904602)"); }
                var edit = CompletableFuture.supplyAsync(() -> {
                    try { return call("PUT", enable + "1", null); }
                    catch (Exception failure) { throw new CompletionException(failure); }
                });
                CompletableFuture<MailResult> submission;
                try {
                    waitForLock("SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND objid=904602 AND NOT granted)");
                    submission = sender.sendAsync(ordinary()).toCompletableFuture();
                    waitForLock("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND "
                            + "wait_event_type='Lock' AND query LIKE 'SELECT purpose FROM freesia.sys_bootstrap%FOR SHARE%')");
                    assertThat(calls.get()).isZero();
                } finally { blocker.rollback(); }
                assertThat(edit.get(5, TimeUnit.SECONDS).asBoolean()).isTrue();
                var r = submission.get(6, TimeUnit.SECONDS); assertThat(r.result()).isEqualTo(SMTP_ACCEPTED);
                assertThat(r.attemptCount()).isOne(); assertThat(detail(r.id()).path("accountId").asString()).isEqualTo(preferred.toString());
                assertThat(page(old).path("total").asInt()).isZero(); assertThat(calls.get()).isOne();
            } finally { execute("DROP TRIGGER s3_enable ON freesia.mail_account"); execute("DROP FUNCTION freesia.s3_enable()"); }
        }
    }
    private void waitForLock(String query) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        do {
            if (jdbc.sql(query).query(Boolean.class).single()) return;
            TimeUnit.MILLISECONDS.sleep(10);
        } while (System.nanoTime() < deadline);
        fail("Expected a PostgreSQL lock waiter before the bounded deadline");
    }

    @Test void aFailedResultWritePermanentlyStopsRetryEvenWhenItsBoundedCompensationSucceeds() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, s -> s.rcptReplies=List.of(450));
             var fault = new Fault("finish", "BEFORE UPDATE ON freesia.mail_attempt", "NEW.safe_reason IS NOT NULL", 1)) {
            account(peer.port(), 100); var r = sender.send(ordinary());
            assertThat(r.result()).isEqualTo(NOT_ACCEPTED_TEMPORARY); assertThat(r.recordConfirmed()).isTrue();
            assertThat(fault.count()).isEqualTo(2); assertThat(r.attemptCount()).isOne(); assertThat(calls.get()).isOne();
            assertThat(detail(r.id()).path("attempts").get(0).path("targets").get(0).path("result").asString()).isEqualTo("RCPT_REJECTED");
        }
    }

    @Test void missingRequiredTestRecordRejectsTheSendBeforeAnyTransportCall() throws Exception {
        UUID id = account(9, 100);
        try (var record = new Fault("prepare", "BEFORE INSERT ON freesia.mail_attempt", "TRUE", 1)) {
            denied(MailErrorCode.PERSISTENCE_UNCONFIRMED,
                    () -> sender.test(id, "one@example.test", "zh", source()));
            assertThat(record.count()).isOne();
            assertThat(calls.get()).isZero();
        }
    }

    @Test void sentTestWithMissingRecordLogsInHostLanguageAndDoesNotSendAgain() throws Exception {
        var log = (Logger) LoggerFactory.getLogger("com.freesia.system.notification.internal.delivery");
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        log.addAppender(events);
        try (var peer = new LoopbackSmtp(identity, true);
             var record = new Fault("finish", "BEFORE UPDATE ON freesia.mail_attempt", "NEW.safe_reason IS NOT NULL", 3)) {
            var sent = sender.test(account(peer.port(), 100), "one@example.test", "zh", source());
            peer.await();
            assertThat(sent.result()).isEqualTo(SMTP_ACCEPTED);
            assertThat(sent.recordConfirmed()).isFalse();
            assertThat(sent.auditConfirmed()).isTrue();
            assertThat(record.count()).isEqualTo(3);
            assertThat(peer.submissions).isOne();
            assertThat(calls.get()).isOne();
            String prefix = Locale.getDefault(Locale.Category.DISPLAY).getLanguage().equals("zh")
                    ? "邮件发送：" : "Mail delivery: ";
            assertThat(events.list).extracting(ILoggingEvent::getFormattedMessage)
                    .filteredOn(line -> line.contains(sent.id().toString())).singleElement().asString()
                    .isEqualTo(prefix + "messageId=" + sent.id() + " acceptance=ACCEPTED result=SMTP_ACCEPTED "
                            + "recordConfirmed=false auditConfirmed=true");
        } finally {
            log.detachAppender(events);
            events.stop();
        }
    }

    @Test void testMailKeepsKnownAcceptanceWithTwoIndependentThreeWriteFailureBudgets() throws Exception {
        UUID message;
        JsonNode unconfirmed;
        try (var peer = new LoopbackSmtp(identity, true);
             var record = new Fault("finish", "BEFORE UPDATE ON freesia.mail_attempt", "NEW.safe_reason IS NOT NULL", 3);
             var audit = new Fault("audit", "BEFORE INSERT ON freesia.sys_operation_log", "NEW.action='mail:test:result'", 3)) {
            UUID id = account(peer.port(), 100); due(id);
            var r = sender.test(id, "one@example.test", "en", source());
            assertThat(r.result()).isEqualTo(SMTP_ACCEPTED); assertThat(r.attemptCount()).isOne();
            assertThat(r.recordConfirmed()).isFalse(); assertThat(r.auditConfirmed()).isFalse();
            assertThat(record.count()).isEqualTo(3); assertThat(audit.count()).isEqualTo(3); assertThat(calls.get()).isOne();
            var d = detail(r.id()); assertThat(d.path("result").asString()).isEqualTo("EXECUTION_UNCONFIRMED");
            assertThat(d.path("attemptCount").isNull()).isTrue(); assertThat(d.path("recordConfirmed").asBoolean()).isFalse();
            assertThat(getAccount(id).path("failCount").asInt()).isEqualTo(3);
            message = r.id(); unconfirmed = d;
            assertThat(audit(message).valueStream().map(a -> a.path("action").asString()).toList())
                    .containsExactly("system:mail-account:test");
        }
        // Removing both write faults cannot turn a record query into a fourth compensation attempt.
        assertThat(detail(message)).isEqualTo(unconfirmed);
        call("GET", "/api/mail-record/page?purpose=ACCOUNT_TEST", null);
        assertThat(detail(message)).isEqualTo(unconfirmed);
        assertThat(audit(message).valueStream().map(a -> a.path("action").asString()).toList())
                .containsExactly("system:mail-account:test");
        assertThat(calls.get()).isOne();
    }

    /** Test-only PG fault injection. A sequence counts writes even when the affected transaction rolls back. */
    final class Fault implements AutoCloseable {
        final String name, table;
        Fault(String key, String event, String condition, int failures) {
            name = "s3_" + key; table = event.substring(event.indexOf(" ON ") + 4);
            execute("CREATE SEQUENCE freesia." + name + "_seq");
            execute("CREATE FUNCTION freesia." + name + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF " + condition
                    + " THEN IF nextval('freesia." + name + "_seq') <= " + failures + " THEN RAISE EXCEPTION 'fixture write failure';"
                    + " END IF; END IF; RETURN NEW; END $$");
            execute("CREATE TRIGGER " + name + " " + event + " FOR EACH ROW EXECUTE FUNCTION freesia." + name + "()");
        }
        int count() { return jdbc.sql("SELECT last_value FROM freesia." + name + "_seq").query(Integer.class).single(); }
        @Override public void close() {
            execute("DROP TRIGGER " + name + " ON " + table); execute("DROP FUNCTION freesia." + name + "()");
            execute("DROP SEQUENCE freesia." + name + "_seq");
        }
    }
    void execute(String sql) { jdbc.sql(sql).update(); }
    Instant databaseTime() {
        return jdbc.sql("SELECT clock_timestamp()").query((row, ignored) -> row.getTimestamp(1).toInstant()).single();
    }
    void due(UUID id) {
        jdbc.sql("""
                INSERT INTO freesia.mail_health(account_id,config_version,epoch,fail_count,avoid_until)
                SELECT id,config_version,1,3,now()-interval '1 second' FROM freesia.mail_account WHERE id=:id
                ON CONFLICT(account_id) DO UPDATE SET epoch=mail_health.epoch+1,fail_count=3,avoid_until=now()-interval '1 second'
                """).param("id", id).update();
    }
    static void denied(MailErrorCode code, Runnable work) {
        assertThatExceptionOfType(ApiException.class).isThrownBy(work::run).satisfies(error -> assertThat(error.errorCode()).isEqualTo(code));
    }
    UUID account(int smtpPort, int priority) throws Exception {
        UUID id = UUID.fromString(call("POST", "/api/mail-account/create", Map.of("groupId", group.toString(), "name", "S3-"+UUID.randomUUID(),
                "username", LoopbackSmtp.USER, "password", LoopbackSmtp.PASSWORD, "fromAddress", "sender@example.test",
                "host", "127.0.0.1", "port", smtpPort, "sslEnabled", 1, "starttls", 0, "priority", priority)).asString());
        accounts.add(id); return id;
    }
    MailSource source() { return new MailSource(actor, "192.0.2.18", "S3_delivery_test"); }
    MailRequest ordinary() { return request(List.of("one@example.test"), List.of()); }
    MailRequest request(List<String> to, List<String> bcc) {
        return new MailRequest(MailPurpose.NOTIFICATION, "en", to, null, bcc, "private-subject", "private-content", null, null, null, source());
    }
    JsonNode audit(UUID id) throws Exception { return call("GET", "/api/log/operation/observations?targetId=" + id, null); }
    JsonNode getAccount(UUID id) throws Exception { return call("GET", "/api/mail-account/get?id=" + id, null); }
    JsonNode detail(UUID id) throws Exception { return call("GET", "/api/mail-record/get?id=" + id, null); }
    JsonNode page(UUID id) throws Exception { return call("GET", "/api/mail-record/page?accountId=" + id, null); }
    JsonNode call(String method, String path, Object body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(8))
                .header("Accept-Language", "en").header("X-Freesia-CSRF", "1");
        if (token != null) req.header("Authorization", token);
        if (body != null) req.header("Content-Type", "application/json");
        var r = http.send(req.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as("HTTP %s %s", method, path).isEqualTo(200);
        return json.readTree(r.body()).path("data");
    }
}
