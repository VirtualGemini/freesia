package com.freesia.system.notification.internal.management.dto;

import com.freesia.common.error.ErrorCode;

public enum MailErrorCode implements ErrorCode {
    INVALID_INPUT(12001, 400, "notification.error.invalid-input", "Invalid mail settings or message input"),
    NOT_FOUND(12002, 404, "notification.error.not-found", "Mail resource not found"),
    GROUP_REFERENCED(12003, 409, "notification.error.group-referenced", "Remove or reassign all accounts in the group first"),
    SECRET_UNAVAILABLE(12004, 503, "notification.error.secret-unavailable", "The SMTP credential key is unavailable"),
    NO_ACCOUNT(12005, 503, "notification.error.no-account", "No sending account is available"),
    TEMPLATE_INVALID(12006, 400, "notification.error.template-invalid", "Invalid template content or variables: {0}"),
    TEMPLATE_READ_ONLY(12007, 403, "notification.error.template-read-only", "Built-in templates are read-only"),
    TEMPLATE_IMMUTABLE(12008, 409, "notification.error.template-immutable", "Use a copy to change the purpose or language"),
    QUEUE_FULL(12009, 503, "notification.error.queue-full", "Mail was not accepted into the queue"),
    PERSISTENCE_UNCONFIRMED(12010, 503, "notification.error.persistence-unconfirmed", "Mail record or audit persistence was not confirmed"),
    DUPLICATE_RESOURCE(12011, 409, "notification.error.duplicate-resource", "An active resource with this name already exists"),
    TEMPLATE_CONTENT_UNSAFE(12012, 400, "notification.error.template-content-unsafe", "Active or unsafe template content is not allowed: {0}"),
    ENDPOINT_CREDENTIAL_REQUIRED(12013, 400, "notification.error.endpoint-credential-required", "Enter a new SMTP credential when changing the authentication destination"),

    // More specific explanations retain the existing API code and HTTP status.
    GROUP_MISSING(NOT_FOUND, "notification.error.group-missing"),
    TEMPLATE_MISSING(NOT_FOUND, "notification.error.template-missing"),
    RECORD_MISSING(NOT_FOUND, "notification.error.record-missing"),
    GROUP_TAKEN(DUPLICATE_RESOURCE, "notification.error.group-taken"),
    ACCOUNT_TAKEN(DUPLICATE_RESOURCE, "notification.error.account-taken"),
    TEMPLATE_TAKEN(DUPLICATE_RESOURCE, "notification.error.template-taken"),
    DELETE_UNCONFIRMED(PERSISTENCE_UNCONFIRMED, "notification.error.delete-unconfirmed"),
    SAVE_UNCONFIRMED(PERSISTENCE_UNCONFIRMED, "notification.error.save-unconfirmed");

    @Override public String auditPrefix() { return "MAIL_"; }

    private final int code;
    private final int status;
    private final String key;
    private final String diagnostic;

    MailErrorCode(MailErrorCode original, String key) {
        this(original.code(), original.httpStatus(), key, original.message());
    }
    MailErrorCode(int code, int status, String key, String diagnostic) {
        this.code = code; this.status = status; this.key = key; this.diagnostic = diagnostic;
    }
    @Override public int code() { return code; }
    @Override public int httpStatus() { return status; }
    @Override public String i18nKey() { return key; }
    @Override public String message() { return diagnostic; }
}
