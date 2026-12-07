package com.freesia.system.notification.internal.management.dto;

import com.freesia.common.error.ApiException;
import java.util.List;

public record MailPage<T>(List<T> records, long total, int page, int size, long pages) {
    public MailPage(List<T> records, long total, int page, int size) {
        this(records, total, page, size, (total + size - 1) / size);
    }
    public static long offset(int page, int size) {
        if (size < 1 || size > 200 || page < 1) throw new ApiException(MailErrorCode.INVALID_INPUT);
        return (long) (page - 1) * size;
    }
}
