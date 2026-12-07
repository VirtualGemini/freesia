package com.freesia.system.notification.api;

import java.util.UUID;

/** SMTP acceptance is not delivery to an inbox. auditConfirmed applies only to a designated account test. */
public record MailResult(UUID id, Acceptance acceptance, Result result, boolean recordConfirmed,
                         Boolean auditConfirmed, Integer attemptCount) {
    public enum Acceptance { ACCEPTED, NOT_ACCEPTED }
    public enum Result {
        SMTP_ACCEPTED, NOT_ACCEPTED_TEMPORARY, NOT_ACCEPTED_PERMANENT, PARTIALLY_ACCEPTED,
        ACCEPTANCE_UNKNOWN, NOT_ATTEMPTED, EXECUTION_UNCONFIRMED, INTERRUPTED, QUEUED
    }
}
