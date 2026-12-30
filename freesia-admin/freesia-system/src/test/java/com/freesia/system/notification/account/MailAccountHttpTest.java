package com.freesia.system.notification.account;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.OperationAuditProbe;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.notification.transport.LoopbackSmtp;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.*;

import static com.freesia.system.RoleHttpFixture.configuredRole;
import static org.assertj.core.api.Assertions.assertThat;

/** Public HTTP against isolated infrastructure. Every configured SMTP host is loopback. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MailAccountHttpTest.RevocationBarrier.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
class MailAccountHttpTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    static final String KEY = randomKey();
    static String randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
    @DynamicPropertySource static void config(DynamicPropertyRegistry p) {
        ENV.register(p);
        p.add("freesia.mail.credentials.current", () -> "v1");
        p.add("freesia.mail.credentials.keys.v1", () -> KEY);
    }
    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    @TempDir static Path dir;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String owner;
    final Map<String,String> permissions = new HashMap<>();

    @BeforeAll void signIn() throws Exception {
        String initial = UUID.randomUUID().toString();
        Path secret = dir.resolve("initial-password");
        Files.writeString(secret, initial);
        String classpath=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
        var bootstrap=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",classpath,
                SystemTestApplication.class.getName(),"bootstrap-admin", "--username=mail-owner", "--password-file=" + secret,
                "--spring.profiles.active=test", "--spring.datasource.url=" + ENV.url(),
                "--spring.datasource.username=" + ENV.username(), "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=" + ENV.redisHost(), "--spring.data.redis.port=" + ENV.redisPort(),
                "--spring.data.redis.database=" + ENV.redisDatabase(),
                "--spring.data.redis.password=", "--spring.main.banner-mode=off")
                .redirectErrorStream(true).redirectOutput(dir.resolve("bootstrap.log").toFile()).start();
        assertThat(bootstrap.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(bootstrap.exitValue()).isZero();
        owner = data(call("POST", "/api/auth/login", null, Map.of("userName", "mail-owner", "password", initial))).path("token").asString();
        for (var option : data(call("GET", "/api/role/permission-options", owner, null)))
            permissions.put(option.path("authMark").asString(""), option.path("id").asString());
    }

    @Test void groupPageFiltersNameAndBothTimeRangesBeforePagination() throws Exception {
        String match = group(), other = group();
        String prefix = "Group-" + UUID.randomUUID();
        jdbc.sql("""
                UPDATE freesia.mail_group SET name=:prefix || id::text, created_at='2025-01-02T00:00:00Z',
                    updated_at=CASE WHEN id=:match THEN '2025-02-02T00:00:00Z'::timestamptz ELSE '2025-03-02T00:00:00Z'::timestamptz END
                WHERE id IN (:match,:other)
                """).param("prefix",prefix).param("match",UUID.fromString(match)).param("other",UUID.fromString(other)).update();
        String path = "/api/mail-group/page?size=1&name=" + prefix.toLowerCase(java.util.Locale.ROOT);
        assertThat(data(call("GET", path, owner, null)).path("total").asInt()).isEqualTo(2);
        String created = "&createTimeStart=2025-01-02T00:00:00Z&createTimeEnd=2025-01-02T00:00:00Z";
        String edited = "&updateTimeStart=2025-02-02T00:00:00Z&updateTimeEnd=2025-02-02T00:00:00Z";
        var result = data(call("GET", path + created + edited, owner, null));
        assertThat(result.path("total").asInt()).isOne();
        var item = result.path("records").get(0);
        assertThat(item.path("id").asString()).isEqualTo(match);
        assertThat(item.path("createTime").asString()).isEqualTo("2025-01-02T00:00:00Z");
        assertThat(item.path("updateTime").asString()).isEqualTo("2025-02-02T00:00:00Z");
        for (var limit : List.of("createTimeStart=2025-01-03", "createTimeEnd=2025-01-01",
                "updateTimeStart=2025-03-03", "updateTimeEnd=2025-02-01")) {
            var empty = data(call("GET", path + "&" + limit + "T00:00:00Z", owner, null));
            assertThat(empty.path("total").asInt()).isZero();
            assertThat(empty.path("records").size()).isZero();
        }
    }

    @Test void groupPagesRetainOrderedEmptyGroupsAndCountOnlyUndeletedAccounts() throws Exception {
        String prefix = "Counts-" + UUID.randomUUID();
        // Sorting is deliberately different from insertion order, with a tie across the page boundary.
        var ids = jdbc.sql("""
                WITH added AS (
                    INSERT INTO freesia.mail_group(name,sort,deleted)
                    SELECT :prefix || n::text, CASE WHEN n=12 THEN -1 ELSE 0 END, n=13
                    FROM generate_series(1,13) n RETURNING id,sort,deleted)
                SELECT id FROM added WHERE NOT deleted ORDER BY sort,id
                """).param("prefix", prefix).query(String.class).list();
        assertThat(ids).hasSize(12);
        String first = ids.getFirst(), secondPage = ids.get(10), last = ids.getLast();
        create(sender(first));
        create(sender(secondPage));
        String disabled = create(sender(first)), deleted = create(sender(last));
        data(call("PUT", "/api/mail-account/update-enabled?id=" + disabled + "&enabled=0", owner, null));
        data(call("DELETE", "/api/mail-account/delete?id=" + deleted, owner, null));
        data(call("PUT", "/api/mail-group/update-enabled?id=" + last + "&active=0", owner, null));

        String reader = operator(List.of(role("SELF", List.of("system:mail-group:query"))));
        String path = "/api/mail-group/page?name=" + prefix.toLowerCase(java.util.Locale.ROOT) + "&size=10&page=";
        var counts = Map.of(first, 2L, secondPage, 1L);
        for (int number : List.of(1, 2, 3, Integer.MAX_VALUE)) {
            var page = data(call("GET", path + number, reader, null));
            assertThat(page.path("total").asLong()).isEqualTo(12);
            assertThat(page.path("pages").asLong()).isEqualTo(2);
            assertThat(page.path("page").asInt()).isEqualTo(number);
            assertThat(page.path("size").asInt()).isEqualTo(10);
            var actual = new ArrayList<String>();
            for (var row : page.path("records")) {
                String id = row.path("id").asString();
                actual.add(id);
                assertThat(row.path("accountCount").isNumber()).isTrue();
                assertThat(row.path("accountCount").asLong()).isEqualTo(counts.getOrDefault(id, 0L));
                assertThat(row.path("active").asInt()).isEqualTo(id.equals(last) ? 0 : 1);
            }
            int start = (int) Math.min(ids.size(), (number - 1L) * 10);
            assertThat(actual).containsExactlyElementsOf(ids.subList(start, Math.min(start + 10, ids.size())));
            if (number <= 2) {
                var detail = data(call("GET", "/api/mail-group/get?id=" + actual.getFirst(), reader, null));
                assertThat(page.path("records").get(0)).isEqualTo(detail);
            }
        }
    }

    @Test void accountsRequireALiveGroupAndBatchDeletionNeverPartiallyDeletes() throws Exception {
        var input = sender(UUID.randomUUID().toString());
        error(call("POST", "/api/mail-account/create", owner, input), 404, 12002);
        String empty = group();
        String used = group();
        input.put("groupId", used);
        String account = create(input);
        assertThat(jdbc.sql("""
                SELECT g.creator_name='mail-owner' AND g.creator_id=u.id AND a.creator_name=u.username AND a.creator_id=u.id
                    AND h.creator_id=u.id AND h.creator_name=u.username
                FROM freesia.mail_account a JOIN freesia.mail_group g ON g.id=a.group_id
                JOIN freesia.mail_health h ON h.account_id=a.id CROSS JOIN freesia.sys_account u
                WHERE a.id=? AND u.username='mail-owner'
                """).param(UUID.fromString(account)).query(Boolean.class).single()).isTrue();
        var item = data(call("GET", "/api/mail-account/get?id=" + account, owner, null));
        assertThat(item.path("priority").asInt()).isEqualTo(100);
        assertThat(item.path("enabled").asInt()).isOne();
        assertThat(item.path("passwordSet").asBoolean()).isTrue();
        assertThat(item.path("healthStatus").asString()).isEqualTo("NORMAL");
        assertThat(item.path("nextRetryTime").isNull()).isTrue();
        assertThat(item.toString()).doesNotContain("\"password\"", "secretCipher", "secretKeyVersion", input.get("password").toString());
        data(call("PUT", "/api/mail-account/update-enabled?id=" + account + "&enabled=0", owner, null));
        error(call("DELETE", "/api/mail-group/delete-batch?ids=" + empty + "&ids=" + used, owner, null), 409, 12003);
        var groups = data(call("GET", "/api/mail-group/list", owner, null));
        assertThat(groups.toString()).contains(empty, used);
        data(call("PUT", "/api/mail-account/update-enabled?id=" + account + "&enabled=1", owner, null));
        data(call("DELETE", "/api/mail-account/delete?id=" + account, owner, null));
        error(call("GET", "/api/mail-account/get?id=" + account, owner, null), 404, 12002);
        data(call("DELETE", "/api/mail-group/delete-batch?ids=" + empty + "&ids=" + used, owner, null));
    }

    @Test void unchangedCredentialsCannotBeSentToAnEditedAuthenticationEndpoint() throws Exception {
        var input = sender(group());
        String id = create(input);
        input.put("id", id);
        input.put("password", "");
        input.put("remark", "metadata only");
        data(call("PUT", "/api/mail-account/update", owner, input));
        input.put("host", "localhost");
        error(call("PUT", "/api/mail-account/update", owner, input), 400, 12013);
        var previous = data(call("GET", "/api/mail-account/get?id=" + id, owner, null));
        assertThat(previous.path("host").asString()).isEqualTo("127.0.0.1");
        input.put("password", "  fixture replacement  ");
        data(call("PUT", "/api/mail-account/update", owner, input));
        assertThat(data(call("GET", "/api/mail-account/get?id=" + id, owner, null)).path("host").asString()).isEqualTo("localhost");
    }

    @Test void invalidPriorityIsRejectedRatherThanClampedOrTruncated() throws Exception {
        var input = sender(group());
        for (Object bad : List.of(10000, -1, 1.5, "5")) {
            input.put("priority", bad);
            error(call("POST", "/api/mail-account/create", owner, input), 400, 12001);
        }
    }

    @Test void everyMailOperationRequiresItsOwnPermissionEvenForDirectIds() throws Exception {
        var noMail = operator(List.of(role("ALL", List.of())));
        var local = operator(List.of(role("ALL", List.of("system:account:query"))));
        String exactRole = role("SELF", List.of());
        var exact = operator(List.of(exactRole));
        String group = group(), account = create(sender(group)), template = template();
        // This peer has a fresh self-signed certificate, so the production trust store refuses it.
        // The authorized HTTP test still returns a real, single-attempt result without an external mailbox.
        var identity = LoopbackSmtp.identity(dir, "IP:127.0.0.1");
        try (var peer = new LoopbackSmtp(identity, true)) {
            var testAccount = sender(group); testAccount.put("port", peer.port());
            String tested = create(testAccount);
            var update = sender(group); update.put("id", account); update.put("password", "");
            var operations = new ArrayList<Operation>();
            operations.add(new Operation("mail-account:query", "GET", "/mail-account/page", null));
            operations.add(new Operation("mail-account:query", "GET", "/mail-account/get?id=" + account, null));
            operations.add(new Operation("mail-group:query", "GET", "/mail-group/page", null));
            operations.add(new Operation("mail-group:query", "GET", "/mail-group/list", null));
            operations.add(new Operation("mail-group:query", "GET", "/mail-group/get?id=" + group, null));
            operations.add(new Operation("mail-template:query", "GET", "/mail-template/page", null));
            operations.add(new Operation("mail-template:query", "GET", "/mail-template/get?id=" + template, null));
            operations.add(new Operation("mail-account:create", "GET", "/mail-group/options?operation=create", null));
            operations.add(new Operation("mail-account:update", "GET", "/mail-group/options?operation=update", null));
            operations.add(new Operation("mail-account:create", "POST", "/mail-account/create", sender(group)));
            operations.add(new Operation("mail-group:create", "POST", "/mail-group/create", Map.of("name", "new-" + UUID.randomUUID())));
            operations.add(new Operation("mail-template:create", "POST", "/mail-template/create", templateInput()));
            operations.add(new Operation("mail-account:update", "PUT", "/mail-account/update", update));
            operations.add(new Operation("mail-group:update", "PUT", "/mail-group/update", Map.of("id", group, "name", "edited-" + UUID.randomUUID())));
            operations.add(new Operation("mail-template:update", "PUT", "/mail-template/update",
                    Map.of("id", template, "name", "edited-" + UUID.randomUUID(), "sendType", "PASSWORD_CHANGED_NOTICE", "language", "en")));
            operations.add(new Operation("mail-template:editor", "PUT", "/mail-template/update-content",
                    Map.of("id", template, "content", "<p>Edited notice</p>")));
            operations.add(new Operation("mail-account:enable", "PUT", "/mail-account/update-enabled?id=" + account + "&enabled=0", null));
            operations.add(new Operation("mail-group:enable", "PUT", "/mail-group/update-enabled?id=" + group + "&active=0", null));
            operations.add(new Operation("mail-template:enable", "PUT", "/mail-template/update-enabled?id=" + template + "&enabled=1", null));
            operations.add(new Operation("mail-account:test", "POST", "/mail-account/test",
                    Map.of("id", tested, "toEmail", "one@example.test", "language", "en")));
            operations.add(new Operation("mail-account:delete", "DELETE", "/mail-account/delete?id=" + account, null));
            operations.add(new Operation("mail-account:delete", "DELETE", "/mail-account/delete-batch?ids=" + create(sender(group)), null));
            operations.add(new Operation("mail-group:delete", "DELETE", "/mail-group/delete?id=" + group(), null));
            operations.add(new Operation("mail-group:delete", "DELETE", "/mail-group/delete-batch?ids=" + group(), null));
            operations.add(new Operation("mail-template:delete", "DELETE", "/mail-template/delete?id=" + template, null));
            operations.add(new Operation("mail-template:delete", "DELETE", "/mail-template/delete-batch?ids=" + template(), null));
            String record = null;
            for (var operation : operations) {
                JsonNode result = verifyOperation(operation, noMail, local, exact, exactRole);
                if (operation.permission.equals("mail-account:test")) {
                    record = result.path("id").asString();
                    assertThat(result.path("attemptCount").asInt()).isOne();
                    assertThat(result.path("result").asString()).isEqualTo("NOT_ACCEPTED_PERMANENT");
                }
            }
            assertThat(record).isNotNull();
            verifyOperation(new Operation("mail-record:query", "GET", "/mail-record/page", null), noMail, local, exact, exactRole);
            verifyOperation(new Operation("mail-record:query", "GET", "/mail-record/get?id=" + record, null), noMail, local, exact, exactRole);
            peer.await(); assertThat(peer.authCommands).isZero(); assertThat(peer.submissions).isZero();
        }
    }

    @Test void sentMessagesPageBeforeJoiningRecipientsAndAllParticipatingSenders() throws Exception {
        var role = role("SELF", List.of("system:mail-record:query"));
        var reader = operator(List.of(role));
        UUID sender = UUID.randomUUID(), latest = UUID.randomUUID();
        // All 53 matching messages tie. Each has two recipients, two failed attempts by
        // the filtered sender and a successful retry by a different sender.
        var ids = jdbc.sql("""
                INSERT INTO freesia.mail_message(purpose,language,created_at,result,acceptance,attempt_count)
                SELECT 'NOTIFICATION','en','2025-02-01 00:00:00.123456Z','SMTP_ACCEPTED','ACCEPTED',3
                FROM generate_series(1,53) RETURNING id
                """).query(UUID.class).list();
        for (UUID id : ids) {
            jdbc.sql("""
                    INSERT INTO freesia.mail_target(message_id,display_code,role,masked_address,result)
                    VALUES (?,repeat('A',16),'TO','a_b@example.test','SMTP_ACCEPTED'),
                           (?,repeat('B',16),'CC','c*****d@example.test','SMTP_ACCEPTED')
                    """).params(id, id).update();
            jdbc.sql("""
                    INSERT INTO freesia.mail_attempt(message_id,account_id,account_name,result,execution_owner)
                    VALUES (?,?,'Original','NOT_ACCEPTED_TEMPORARY','test'),
                           (?,?,'Original','NOT_ACCEPTED_TEMPORARY','test'),
                           (?,?,'Latest','SMTP_ACCEPTED','test')
                    """).params(id, sender, id, sender, id, latest).update();
        }
        var ordered = jdbc.sql("""
                SELECT DISTINCT message_id FROM freesia.mail_attempt WHERE account_id=? ORDER BY message_id DESC
                """).param(sender).query(String.class).list();
        var path = "/api/mail-record/page?accountId=" + sender + "&purpose=NOTIFICATION&result=SMTP_ACCEPTED"
                + "&from=2025-02-01T00:00:00.123456Z&to=2025-02-02T00:00:00Z&size=10";
        for (int number : List.of(1, 5, 3, 2, 4, 6, 7, Integer.MAX_VALUE)) {
            var page = data(call("GET", path + "&page=" + number, reader, null));
            assertThat(page.path("total").asLong()).isEqualTo(53);
            assertThat(page.path("page").asInt()).isEqualTo(number);
            assertThat(page.path("pages").asInt()).isEqualTo(6);
            int start = (int) Math.min(53, (number - 1L) * 10);
            var actual = new ArrayList<String>();
            for (var record : page.path("records")) {
                actual.add(record.path("id").asString());
                assertThat(record.path("accountId").asString()).isEqualTo(latest.toString());
                assertThat(record.path("attemptCount").asInt()).isEqualTo(3);
                var targets = record.path("targets");
                assertThat(targets.size()).isEqualTo(2);
                assertThat(targets.get(0).path("address").asString()).isEqualTo("a*****b@example.test");
                assertThat(targets.get(1).path("address").asString()).isEqualTo("c*****d@example.test");
            }
            assertThat(actual).containsExactlyElementsOf(ordered.subList(start, Math.min(53, start + 10)));
            assertThat(page.hasNonNull("nextCursor")).isEqualTo(number < 6);
            if (number < 6) {
                var next = data(call("GET", path + "&page=" + (number + 1) + "&cursor="
                        + page.path("nextCursor").asString(), reader, null));
                assertThat(next).isEqualTo(data(call("GET", path + "&page=" + (number + 1), reader, null)));
            }
        }
        var excluded = path.replace("2025-02-02T00:00:00Z", "2025-02-01T00:00:00.123456Z")
                .replace("from=2025-02-01T00:00:00.123456Z", "from=2025-01-01T00:00:00Z");
        assertThat(data(call("GET", excluded, reader, null)).path("total").asInt()).isZero();
        var fifth = data(call("GET", path + "&page=5", reader, null));
        String after = "&page=6&cursor=" + fifth.path("nextCursor").asString();
        // Newer messages move numbered pages but cannot change the continuation boundary.
        jdbc.sql("""
                WITH added AS (
                    INSERT INTO freesia.mail_message(purpose,language,created_at,result,acceptance)
                    SELECT 'NOTIFICATION','en','2025-02-01 01:00Z','SMTP_ACCEPTED','ACCEPTED' FROM generate_series(1,10)
                    RETURNING id)
                INSERT INTO freesia.mail_attempt(message_id,account_id,result,execution_owner)
                SELECT id,?,'SMTP_ACCEPTED','test' FROM added
                """).param(sender).update();
        var last = data(call("GET", path + after, reader, null));
        assertThat(last.path("total").asInt()).isEqualTo(63);
        assertThat(last.path("records").size()).isEqualTo(3);
        assertThat(last.path("records").get(0).path("id").asString()).isEqualTo(ordered.get(50));
        assertThat(last.hasNonNull("nextCursor")).isFalse();
        assertThat(data(call("GET", excluded + after, reader, null)).path("total").asInt()).isZero();
        error(call("GET", path + "&cursor=!", reader, null), 400, 400);
        rolePermissions(role, List.of("system:mail-account:query"));
        forbidden(call("GET", path + after, reader, null));
    }

    @Test void groupEnableIsIndependentAndCannotBeSmuggledThroughAnOrdinaryEdit() throws Exception {
        String group = group();
        var editor = operator(List.of(role("SELF", List.of("system:mail-group:update"))));
        data(call("PUT", "/api/mail-group/update", editor, Map.of("id", group, "name", "metadata edit")));
        forbidden(call("PUT", "/api/mail-group/update", editor, Map.of("id", group, "name", "forbidden edit", "active", 0)));
        forbidden(call("PUT", "/api/mail-group/update-enabled?id=" + group + "&active=0", editor, null));
        var unchanged = data(call("GET", "/api/mail-group/get?id=" + group, owner, null));
        assertThat(unchanged.path("name").asString()).isEqualTo("metadata edit");
        assertThat(unchanged.path("active").asInt()).isOne();
        String enabler = operator(List.of(role("ALL", List.of("system:mail-group:enable"))));
        data(call("PUT", "/api/mail-group/update-enabled?id=" + group + "&active=0", enabler, null));
        forbidden(call("PUT", "/api/mail-group/update", enabler, Map.of("id", group, "name", "unauthorized rename", "active", 1)));
        assertThat(data(call("GET", "/api/mail-group/get?id=" + group, owner, null)).path("active").asInt()).isZero();
    }

    @Test void pendingRevocationIsRecheckedBeforeFileAndMailChangesAndReads() throws Exception {
        String group = group(), account = create(sender(group)), template = template();
        String role = role("ALL", List.of("system:file-config:enable", "system:mail-group:enable", "system:mail-account:update",
                "system:mail-account:create", "system:mail-template:enable", "system:mail-record:query"));
        String operator = operator(List.of(role));
        var oldAccount = data(call("GET", "/api/mail-account/get?id=" + account, owner, null));
        var edit = sender(group); edit.put("id", account); edit.put("password", ""); edit.put("name", "must not commit");
        var operations = List.of(
                new Operation("file-config:enable", "PUT", "/file-config/update-enabled?id=" + UUID.randomUUID() + "&enabled=1", null),
                new Operation("mail-group:enable", "PUT", "/mail-group/update-enabled?id=" + group + "&active=0", null),
                new Operation("mail-account:update", "PUT", "/mail-account/update", edit),
                new Operation("mail-template:enable", "PUT", "/mail-template/update-enabled?id=" + template + "&enabled=1", null),
                new Operation("mail-account:create", "GET", "/mail-group/options?operation=create", null),
                new Operation("mail-record:query", "GET", "/mail-record/page", null),
                new Operation("mail-record:query", "GET", "/mail-record/get?id=" + UUID.randomUUID(), null));
        RevocationBarrier.target = role;
        RevocationBarrier.entered = new CountDownLatch(1); RevocationBarrier.release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var revocation = pool.submit(() -> call("PUT", "/api/role/" + role + "/status", owner, Map.of("enabled", false)));
            List<Future<HttpResponse<String>>> pending = new ArrayList<>();
            try {
                assertThat(RevocationBarrier.entered.await(5, TimeUnit.SECONDS)).isTrue();
                for (var op : operations) pending.add(pool.submit(() -> call(op.method, "/api" + op.path, operator, op.body)));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                int waiting;
                do {
                    waiting = jdbc.sql("""
                            SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock'
                            AND query LIKE 'SELECT pg_advisory_xact_lock%'
                            """).query(Integer.class).single();
                    if (waiting >= operations.size()) break;
                    Thread.sleep(10);
                } while (System.nanoTime() < deadline);
                assertThat(waiting).as("requests wait for the authoritative revocation transaction").isEqualTo(operations.size());
                assertThat(pending).allMatch(f -> !f.isDone());
            } finally { RevocationBarrier.release.countDown(); }
            data(revocation.get(5, TimeUnit.SECONDS));
            for (var response : pending) forbidden(response.get(5, TimeUnit.SECONDS));
        } finally { RevocationBarrier.target = null; RevocationBarrier.release.countDown(); }
        assertThat(data(call("GET", "/api/mail-account/get?id=" + account, owner, null))).isEqualTo(oldAccount);
        assertThat(data(call("GET", "/api/mail-group/get?id=" + group, owner, null)).path("active").asInt()).isOne();
        assertThat(data(call("GET", "/api/mail-template/get?id=" + template, owner, null)).path("enabled").asInt()).isZero();
    }

    @Import(OperationAuditProbe.Configuration.class)
    @TestConfiguration(proxyBeanMethods = false)
    static class RevocationBarrier implements OperationAuditProbe {
        static volatile String target;
        static volatile CountDownLatch entered, release;
        @Override public void beforeOperation(OperationAudit event) throws InterruptedException {
            if (event.success() && event.action().equals("system:role:status") && event.targetId().equals(target)) {
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Revocation fixture timed out");
            }
        }
    }

    private record Operation(String permission, String method, String path, Object body) {}
    private JsonNode verifyOperation(Operation op, String empty, String local, String exact, String role) throws Exception {
        for (String denied : List.of(empty, local)) forbidden(call(op.method, "/api" + op.path, denied, op.body));
        String prefix = op.permission.substring(0, op.permission.indexOf(':') + 1);
        String other = op.permission.endsWith(":query") ? prefix + "create" : prefix + "query";
        if (prefix.equals("mail-record:")) other = "mail-account:query";
        rolePermissions(role, List.of("system:" + other));
        forbidden(call(op.method, "/api" + op.path, exact, op.body));
        rolePermissions(role, List.of("system:" + op.permission));
        var response = call(op.method, "/api" + op.path, exact, op.body);
        assertThat(response.statusCode()).as("%s %s with only %s: %s", op.method, op.path, op.permission, response.body()).isEqualTo(200);
        return data(response);
    }
    private String role(String scope, List<String> use) throws Exception {
        String name = "mail-" + UUID.randomUUID();
        return configuredRole((method, path, body) -> data(call(method, path, owner, body)),
                name, name, scope, List.of(), permissionIds(use));
    }
    private List<String> permissionIds(List<String> names) {
        return names.stream().map(name -> {
            assertThat(permissions).containsKey(name);
            return permissions.get(name);
        }).toList();
    }
    private void rolePermissions(String role, List<String> use) throws Exception {
        var fields = data(call("GET", "/api/role/" + role, owner, null));
        var input = new LinkedHashMap<String,Object>();
        for (String field : List.of("dataScope", "customOrganizationIds"))
            input.put(field, fields.get(field));
        input.put("menuIds", permissionIds(use));
        data(call("PUT", "/api/role/" + role + "/permissions", owner, input));
    }
    private String operator(List<String> roles) throws Exception {
        String username = "mail-" + UUID.randomUUID(), password = UUID.randomUUID().toString();
        data(call("POST", "/api/account", owner, Map.of("username", username, "password", password, "roleIds", roles)));
        return data(call("POST", "/api/auth/login", null, Map.of("userName", username, "password", password))).path("token").asString();
    }
    private Map<String,Object> templateInput() {
        return Map.of("name", "mail-" + UUID.randomUUID(), "sendType", "PASSWORD_CHANGED_NOTICE", "language", "en");
    }
    private String template() throws Exception { return data(call("POST", "/api/mail-template/create", owner, templateInput())).asString(); }
    private void forbidden(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
        assertThat(response.headers().firstValue("X-Trace-Id")).isPresent();
    }

    String group() throws Exception {
        return data(call("POST", "/api/mail-group/create", owner, Map.of("name", "group-" + UUID.randomUUID()))).asString();
    }
    Map<String,Object> sender(String group) {
        return new LinkedHashMap<>(Map.of("groupId", group, "name", "sender-" + UUID.randomUUID(),
                "username", "smtp login", "password", "  " + UUID.randomUUID() + "  ", "host", "127.0.0.1", "port", 465,
                "fromAddress", "sender@example.invalid", "sslEnabled", 1, "starttls", 0));
    }
    String create(Map<String,Object> input) throws Exception {
        return data(call("POST", "/api/mail-account/create", owner, input)).asString();
    }
    JsonNode data(HttpResponse<String> r) {
        assertThat(r.statusCode()).as("HTTP status").isEqualTo(200);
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
}
