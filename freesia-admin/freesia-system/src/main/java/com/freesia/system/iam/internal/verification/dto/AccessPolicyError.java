package com.freesia.system.iam.internal.verification.dto;

import com.freesia.common.error.ErrorCode;

public enum AccessPolicyError implements ErrorCode {
    LOGIN_DISABLED(10116, 403, "iam.error.login-disabled", "This sign-in method is disabled"),
    RECOVERY_DISABLED(10112, 403, "iam.error.recovery-disabled", "Password recovery is unavailable");

    private final int code;
    private final int status;
    private final String key;
    private final String message;
    AccessPolicyError(int code, int status, String key, String message) {
        this.code = code; this.status = status; this.key = key; this.message = message;
    }
    public int code() { return code; }
    public int httpStatus() { return status; }
    public String i18nKey() { return key; }
    public String message() { return message; }
}
