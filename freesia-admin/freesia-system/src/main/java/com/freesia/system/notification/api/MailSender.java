package com.freesia.system.notification.api;

import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** One logical message per invocation. No external SMTP work participates in the caller's transaction. */
public interface MailSender {
    /** Synchronous outcome for callers that must distinguish safe retries from uncertain submissions. */
    MailDelivery deliver(MailRequest request);
    MailResult send(MailRequest request);
    /** Returns only after audit and real queue admission. Never falls back to synchronous delivery. */
    CompletionStage<MailResult> sendAsync(MailRequest request);
    /** Administrative operation; requires the specified actor's account-test permission. */
    MailResult test(UUID accountId, String to, String language, MailSource source);
}
