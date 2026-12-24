package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;

import java.util.Locale;

public final class SecurityEmails {
    private SecurityEmails() {}

    /** Reject undeliverable mailbox syntax before saving a new address, without changing existing sign-in aliases. */
    public static String bindingEmail(String value) {
        String email = normalizeEmail(value);
        int at = email.indexOf('@');
        if (at > 64 || email.startsWith(".") || email.contains("..") || email.charAt(at - 1) == '.')
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        for (String label : email.substring(at + 1).split("\\.")) {
            if (label.isEmpty() || label.length() > 63 || label.startsWith("-") || label.endsWith("-"))
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
        }
        return email;
    }

    public static String normalizeEmail(String value) {
        if (value == null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        String email = value.trim().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !email.matches("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}"))
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        return email;
    }
}
