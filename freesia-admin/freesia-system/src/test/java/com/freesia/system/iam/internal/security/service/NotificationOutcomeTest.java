package com.freesia.system.iam.internal.security.service;

import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.notification.api.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;

import java.util.UUID;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationOutcomeTest {
    @Test void oneNotificationUsesTheTransportResultEvenIfHistoryIsUnconfirmed() {
        var sender = new Sender();
        var codes = new EmailCodes(null, sender, null, new RuntimeLogMessages(new StaticMessageSource()));
        var account = new SecurityRecord(UUID.randomUUID(), "user", "zh", null, 0, null, null, null);
        int calls = 0;
        for (var purpose : new MailPurpose[]{MailPurpose.PASSWORD_CHANGED_NOTICE, MailPurpose.EMAIL_CHANGED_NOTICE}) {
            assertThat(codes.notify(account, null, purpose, MailSource.system())).isEqualTo("NOT_REQUIRED");
            assertThat(sender.calls).isEqualTo(calls);
            for (var result : new MailResult.Result[]{MailResult.Result.SMTP_ACCEPTED,
                    MailResult.Result.NOT_ACCEPTED_PERMANENT, MailResult.Result.ACCEPTANCE_UNKNOWN}) {
                sender.result = result;
                assertThat(codes.notify(account, "user@example.invalid", purpose, MailSource.system())).isEqualTo(result.name());
                assertThat(sender.calls).isEqualTo(++calls);
            }
        }
    }

    private static final class Sender implements MailSender {
        private int calls;
        private MailResult.Result result;
        public MailDelivery deliver(MailRequest request) { return new MailDelivery(send(request), null); }
        public MailResult send(MailRequest request) {
            calls++;
            return new MailResult(UUID.randomUUID(), MailResult.Acceptance.ACCEPTED, result, false, null, 1);
        }
        public CompletionStage<MailResult> sendAsync(MailRequest request) { throw new AssertionError(); }
        public MailResult test(UUID accountId, String to, String language, MailSource source) { throw new AssertionError(); }
    }
}
