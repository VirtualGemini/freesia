package com.freesia.system.notification.api;

import java.util.List;
import java.util.Map;

/** Explicit recipient language and source. A template takes variables instead of direct content. */
public record MailRequest(MailPurpose purpose, String language, List<String> to, List<String> cc, List<String> bcc,
                          String subject, String text, String html, Map<String, ?> variables,
                          List<MailAttachment> attachments, MailSource source) {
    @Override public String toString() { return "MailRequest[redacted]"; }
}
