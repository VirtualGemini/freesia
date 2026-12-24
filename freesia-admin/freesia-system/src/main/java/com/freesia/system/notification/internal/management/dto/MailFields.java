package com.freesia.system.notification.internal.management.dto;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.MailInputError;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

public final class MailFields {
    private MailFields() {}
    public static String text(String value, int max, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) throw invalid();
            return null;
        }
        if (value.length() > max || value.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        return value.strip();
    }
    public static int integer(Object raw, int fallback, int low, int high) {
        if (raw == null) return fallback;
        if (!(raw instanceof Integer || raw instanceof Long)) throw invalid();
        long n = ((Number) raw).longValue();
        if (n < low || n > high) throw invalid();
        return (int)n;
    }
    public static List<UUID> ids(List<UUID> values) {
        if (values == null || values.isEmpty() || values.size() > 200 || values.stream().anyMatch(java.util.Objects::isNull)) throw invalid();
        return List.copyOf(new LinkedHashSet<>(values));
    }
    public static ApiException invalid() { return new ApiException(MailInputError.INVALID_INPUT); }
    public static ApiException groupMissing() { return new ApiException(MailErrorCode.GROUP_MISSING); }
    public static ApiException notFound() { return new ApiException(MailErrorCode.NOT_FOUND); }
}
