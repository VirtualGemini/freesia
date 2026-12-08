package com.freesia.system.notification.internal.delivery.service;

import com.freesia.system.notification.api.MailAttachment;
import com.freesia.system.notification.internal.account.dto.SenderAccount;

import java.util.List;
import java.util.Map;

/** One attempt. No hidden retries, persistence or unclassified protocol text across this boundary. */
public interface MailTransport {
    Report deliver(SenderAccount account, String password, Envelope envelope);

    record Envelope(String subject, String text, String html, List<Target> targets, List<MailAttachment> attachments) {
        public Envelope { targets = List.copyOf(targets); attachments = List.copyOf(attachments); }
        @Override public String toString() { return "Envelope[redacted]"; }
    }
    record Target(String code, String role, String address) {
        @Override public String toString() { return "Target[" + role + "," + code + "]"; }
    }
    enum Outcome { SMTP_ACCEPTED, NOT_ACCEPTED_TEMPORARY, NOT_ACCEPTED_PERMANENT, PARTIALLY_ACCEPTED, ACCEPTANCE_UNKNOWN }
    enum Reason { ACCEPTED, ACCOUNT_TEMPORARY, ACCOUNT_PERMANENT, ADDRESS_TEMPORARY, ADDRESS_PERMANENT,
        MESSAGE_REJECTED, TRANSPORT_UNKNOWN, RESOURCE_FAILURE }
    enum TargetResult { SMTP_ACCEPTED, NOT_ACCEPTED, RCPT_GRANTED, RCPT_REJECTED, NOT_ATTEMPTED, ACCEPTANCE_UNKNOWN }
    /** executionEnded requires positive evidence that execution cannot continue; a lease expiry is not evidence. */
    record Report(Outcome outcome, Reason reason, Map<String, TargetResult> targets, boolean executionEnded) {
        public Report { targets = Map.copyOf(targets); }
    }
}
