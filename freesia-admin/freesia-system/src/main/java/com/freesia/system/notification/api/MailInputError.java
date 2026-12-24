package com.freesia.system.notification.api;

import com.freesia.common.error.ErrorCode;

/** Shared by public mail input validation and the internal request validators. */
public enum MailInputError implements ErrorCode {
    INVALID_INPUT;

    @Override public int code() { return 12001; }
    @Override public String i18nKey() { return "notification.error.invalid-input"; }
    @Override public String message() { return "Invalid mail settings or message input"; }
    @Override public String auditPrefix() { return "MAIL_"; }
}
