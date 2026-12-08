package com.freesia.system.notification.internal.template.dto;

/** Transient message parts. Never write these values to logs, audit or delivery records. */
public record RenderedMail(String subject, String html, String text) {
    @Override public String toString() { return "RenderedMail[redacted]"; }
}
