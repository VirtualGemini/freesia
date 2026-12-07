package com.freesia.system.notification.api;

import org.springframework.core.io.InputStreamSource;

/** Caller-authorized source, never a path or a URL. The sender closes each stream it opens. */
public record MailAttachment(String filename, String contentType, InputStreamSource source, String contentId) {
    public static MailAttachment attachment(String filename, InputStreamSource source, String contentType) {
        return new MailAttachment(filename, contentType, source, null);
    }

    public static MailAttachment inline(String contentId, String filename, InputStreamSource source, String contentType) {
        if (contentId == null) throw new IllegalArgumentException("Missing content ID");
        return new MailAttachment(filename, contentType, source, contentId);
    }

    public boolean inline() { return contentId != null; }
    @Override public String toString() { return "MailAttachment[redacted]"; }
}
