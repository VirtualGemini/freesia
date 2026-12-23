package com.freesia.system.iam.internal.security.dto;

import com.freesia.common.error.ErrorCode;

public enum SecurityError implements ErrorCode {
    PROOF_INVALID(10101, 400, "iam.error.security-proof", "The proof expired, was used, or the security state changed"),
    VERIFICATION_FAILED(10102, 400, "iam.error.security-verification", "The password or verification code is invalid"),
    FACTOR_UNAVAILABLE(10103, 400, "iam.error.security-factor", "This verification method is not enabled for this action"),
    STATE_CHANGED(10104, 409, "iam.error.security-state", "Security settings changed; reload and verify again"),
    SECRET_UNAVAILABLE(10105, 503, "iam.error.security-secret", "The security encryption key is unavailable"),
    CODE_REPLAYED(10106, 400, "iam.error.security-replay", "This authenticator code has already been used; wait for the next code"),
    EMAIL_USED(10107, 409, "iam.error.security-email-used", "This security email is unavailable"),
    CODE_TOO_SOON(10108, 429, "iam.error.security-send-interval", "Wait before requesting another code"),
    CODE_EXHAUSTED(10109, 400, "iam.error.security-code-exhausted", "The code expired or reached its error limit; request a new code"),
    MAIL_UNCONFIRMED(10110, 503, "iam.error.security-mail-unconfirmed", "Mail acceptance could not be confirmed; do not automatically resend"),
    MAIL_REJECTED(10111, 503, "iam.error.security-mail-rejected", "The mail was not accepted; you may request a new code"),
    LOGIN_DISABLED(10116, 403, "iam.error.login-disabled", "This sign-in method is disabled"),
    RECOVERY_DISABLED(10112, 403, "iam.error.recovery-disabled", "Password recovery is unavailable"),
    RECOVERY_UNCERTAIN(10113, 503, "iam.error.recovery-uncertain", "Password reset could not be confirmed"),
    PASSWORD_UNCHANGED(10114, 400, "iam.error.recovery-unchanged", "Request a new code and choose a different password"),
    RECOVERY_MAIL_UNAVAILABLE(10115, 503, "iam.error.recovery-mail-unavailable", "Cannot send a verification code");

    private final int code;
    private final int status;
    private final String key;
    private final String message;
    SecurityError(int code, int status, String key, String message) {
        this.code = code; this.status = status; this.key = key; this.message = message;
    }
    public int code() { return code; }
    public int httpStatus() { return status; }
    public String i18nKey() { return key; }
    public String message() { return message; }
}
