package com.freesia.system.notification.api;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;

/** Content classification, not an authorization to log in or to perform a security operation. */
public enum MailPurpose {
    LOGIN_CODE, LOGIN_MFA_CODE, REGISTER_CODE, PASSWORD_RESET_CODE, BIND_EMAIL_CODE, REBIND_EMAIL_CODE,
    EMAIL_LOGIN_ENABLE_CODE, SENSITIVE_OPERATION_CODE, EMAIL_CHANGED_NOTICE, PASSWORD_CHANGED_NOTICE,
    NOTIFICATION, ACCOUNT_TEST;

    // REGISTER_CODE remains readable only in historical mail records.
    public boolean isTemplate() { return this != REGISTER_CODE && this != NOTIFICATION && this != ACCOUNT_TEST; }
    public boolean isCode() { return isTemplate() && this != EMAIL_CHANGED_NOTICE && this != PASSWORD_CHANGED_NOTICE; }

    public static MailPurpose require(String code) {
        if (code != null) {
            try { return valueOf(code); } catch (IllegalArgumentException ignored) { /* stable error below */ }
        }
        throw new ApiException(MailErrorCode.INVALID_INPUT);
    }
}
