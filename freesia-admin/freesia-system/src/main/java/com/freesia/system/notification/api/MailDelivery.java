package com.freesia.system.notification.api;

/** A synchronous submission has either a receipt or a failure before a receipt was returned. */
public record MailDelivery(MailResult receipt, Failure failure) {
    public enum Failure { REJECTED, ADMISSION_UNCONFIRMED, UNKNOWN }
    public enum Transport { ACCEPTED, NOT_ACCEPTED, UNKNOWN }

    public MailDelivery {
        if ((receipt == null) == (failure == null)) throw new IllegalArgumentException("Expected a receipt or failure");
    }

    /** Queue admission is not SMTP acceptance. A missing ledger acknowledgement cannot undo SMTP acceptance. */
    public Transport transport() {
        if (failure != null) return failure == Failure.REJECTED ? Transport.NOT_ACCEPTED : Transport.UNKNOWN;
        if (receipt.acceptance() == MailResult.Acceptance.NOT_ACCEPTED) return Transport.NOT_ACCEPTED;
        return switch (receipt.result()) {
            case SMTP_ACCEPTED -> Transport.ACCEPTED;
            case NOT_ACCEPTED_PERMANENT, NOT_ACCEPTED_TEMPORARY, NOT_ATTEMPTED -> Transport.NOT_ACCEPTED;
            case PARTIALLY_ACCEPTED, ACCEPTANCE_UNKNOWN, EXECUTION_UNCONFIRMED, INTERRUPTED, QUEUED -> Transport.UNKNOWN;
        };
    }
}
