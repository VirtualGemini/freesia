package com.freesia.system.notification.internal.template.dto;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import org.springframework.context.support.DefaultMessageSourceResolvable;

import java.util.Locale;

public final class TemplateErrors {
    private TemplateErrors() {}

    // Retain the category in the exception; resolve the explanation only at the HTTP boundary.
    private static DefaultMessageSourceResolvable reason(String category) {
        String key = "notification.message.template." + category.toLowerCase(Locale.ROOT).replace('_', '-');
        return new DefaultMessageSourceResolvable(new String[] {key}) {
            @Override public String toString() { return category; }
        };
    }
    public static ApiException invalid(String category) { return new ApiException(MailErrorCode.TEMPLATE_INVALID, reason(category)); }
    public static ApiException unsafe(String category) { return new ApiException(MailErrorCode.TEMPLATE_CONTENT_UNSAFE, reason(category)); }
}
