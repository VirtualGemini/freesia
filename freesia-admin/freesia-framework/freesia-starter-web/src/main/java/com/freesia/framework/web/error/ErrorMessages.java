package com.freesia.framework.web.error;

import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.web.RuntimeLogMessages;
import org.slf4j.LoggerFactory;
import org.springframework.context.NoSuchMessageException;
import com.freesia.common.error.ErrorCode;
import org.springframework.context.MessageSource;

import java.util.Locale;

/**
 * Renders stable error identities through the shared MessageSource. Exceptions keep diagnostic text;
 * only the outgoing response uses the request locale.
 */
public class ErrorMessages {
    private final MessageSource messages;

    private final RuntimeLogMessages logs;

    public ErrorMessages(MessageSource messages, RuntimeLogMessages logs) {
        this.logs = logs;
        this.messages = messages;
    }

    public String resolve(ErrorCode code, Object[] args, Locale locale) {
        String key = code.i18nKey();
        try {
            String message = messages.getMessage(key, args, null, locale);
            if (message != null && !message.equals(key)) return message;
        } catch (NoSuchMessageException | IllegalArgumentException invalid) {
            // A nested reason can be missing even when the outer error is translated.
        }
        LoggerFactory.getLogger(ErrorMessages.class).error(logs.resolve("common.message.log.untranslated",
                key, Integer.toString(code.code())));
        var fallback = CommonErrorCode.ofStatus(code.httpStatus()).orElse(CommonErrorCode.INTERNAL_ERROR);
        return messages.getMessage(fallback.i18nKey(), null,
                "zh".equals(locale.getLanguage()) ? "暂时无法完成操作，请联系管理员。"
                        : "This action is unavailable. Please contact your administrator.", locale);
    }
}
