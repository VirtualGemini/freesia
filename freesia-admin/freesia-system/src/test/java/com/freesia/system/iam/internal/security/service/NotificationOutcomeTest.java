package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.brand.api.ProductNames;
import com.freesia.system.notification.api.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationOutcomeTest {
    private static final ProductNames PRODUCTS = () -> new ProductNames.Snapshot("Freesia", "Freesia");

    @Test void issuerAndAccountAreEncodedSeparatelyWhenProvisioning() {
        assertThat(Totp.uri("TEST", "someone+test", "A & B"))
                .startsWith("otpauth://totp/A%20%26%20B:someone%2Btest?")
                .contains("&issuer=A%20%26%20B&");
    }

    @Test void oneNotificationUsesTheTransportResultEvenIfHistoryIsUnconfirmed() {
        var sender = new Sender();
        var notices = new SecurityNotices(sender, new RuntimeLogMessages(new StaticMessageSource()), PRODUCTS);
        var account = new SecurityRecord(UUID.randomUUID(), "user", "zh", null, 0, null, null, null);
        int calls = 0;
        for (var purpose : new MailPurpose[]{MailPurpose.PASSWORD_CHANGED_NOTICE, MailPurpose.EMAIL_CHANGED_NOTICE}) {
            assertThat(notices.notify(account, null, purpose, MailSource.system())).isEqualTo("NOT_REQUIRED");
            assertThat(sender.calls).isEqualTo(calls);
            for (var result : new MailResult.Result[]{MailResult.Result.SMTP_ACCEPTED,
                    MailResult.Result.NOT_ACCEPTED_PERMANENT, MailResult.Result.ACCEPTANCE_UNKNOWN}) {
                sender.result = result;
                assertThat(notices.notify(account, "user@example.invalid", purpose, MailSource.system())).isEqualTo(result.name());
                assertThat(sender.calls).isEqualTo(++calls);
            }
        }
    }

    @Test void onlyDefiniteRejectionReleasesTheReservedCode() {
        var sender = new Sender();
        var store = new CodeStore();
        var codes = new EmailCodes(store, sender, null, new RuntimeLogMessages(new StaticMessageSource()), PRODUCTS);
        var notices = new SecurityNotices(sender, new RuntimeLogMessages(new StaticMessageSource()), PRODUCTS);
        var pending = new EmailCodes.Pending(UUID.randomUUID(), "user@example.invalid", "LOGIN", "v", "digest",
                "012345", "en", "user", MailPurpose.LOGIN_CODE);
        var mapper = JsonMapper.builder().build();
        for (var result : MailResult.Result.values()) {
            sender.result = result;
            store.releases = 0;
            if (result == MailResult.Result.SMTP_ACCEPTED) {
                var response = codes.deliver(pending, MailSource.system());
                assertThat(mapper.writeValueAsString(response)).isEqualTo(mapper.writeValueAsString(sender.receipt));
                assertThat(sender.request.variables().get("validityMinutes")).isEqualTo(5L);
                assertThat(store.releases).isZero();
                continue;
            }
            boolean rejected = List.of(MailResult.Result.NOT_ACCEPTED_TEMPORARY, MailResult.Result.NOT_ACCEPTED_PERMANENT,
                    MailResult.Result.NOT_ATTEMPTED).contains(result);
            var error = org.junit.jupiter.api.Assertions.assertThrows(ApiException.class,
                    () -> codes.deliver(pending, MailSource.system()));
            assertThat(error.errorCode()).isEqualTo(rejected ? SecurityError.MAIL_REJECTED : SecurityError.MAIL_UNCONFIRMED);
            assertThat(store.releases).isEqualTo(rejected ? 1 : 0);
        }
        for (var failure : MailDelivery.Failure.values()) {
            sender.failure = failure;
            store.releases = 0;
            org.junit.jupiter.api.Assertions.assertThrows(ApiException.class, () -> codes.deliver(pending, MailSource.system()));
            assertThat(store.releases).isEqualTo(failure == MailDelivery.Failure.REJECTED ? 1 : 0);
            assertThat(notices.notify("user", "en", pending.email(), MailPurpose.EMAIL_CHANGED_NOTICE, MailSource.system()))
                    .isEqualTo(failure == MailDelivery.Failure.UNKNOWN ? "UNCONFIRMED" : "NOT_ATTEMPTED");
        }
    }

    private static final class CodeStore extends StringRedisTemplate {
        int releases;
        @Override public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            assertThat(args).containsExactly("digest");
            releases++;
            return null;
        }
    }

    private static final class Sender implements MailSender {
        private int calls;
        private MailResult.Result result;
        private MailDelivery.Failure failure;
        private MailRequest request;
        private MailResult receipt;
        public MailDelivery deliver(MailRequest request) {
            this.request = request;
            return failure == null ? new MailDelivery(send(request), null) : new MailDelivery(null, failure);
        }
        public MailResult send(MailRequest request) {
            calls++;
            return receipt = new MailResult(UUID.randomUUID(), MailResult.Acceptance.ACCEPTED, result, false, null, 1);
        }
        public CompletionStage<MailResult> sendAsync(MailRequest request) { throw new AssertionError(); }
        public MailResult test(UUID accountId, String to, String language, MailSource source) { throw new AssertionError(); }
    }
}
