package com.freesia.framework.web;

import org.springframework.context.MessageSource;
import org.springframework.context.NoSuchMessageException;

import java.util.Arrays;
import java.util.Locale;

/** Application diagnostics follow the process display language, never a request or a recipient. */
public final class RuntimeLogMessages {
    private final MessageSource messages;
    private final Locale locale;

    public RuntimeLogMessages(MessageSource messages) {
        this(messages, Locale.getDefault(Locale.Category.DISPLAY));
    }

    RuntimeLogMessages(MessageSource messages, Locale displayLanguage) {
        this.messages = messages;
        this.locale = "zh".equals(displayLanguage.getLanguage()) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
    }

    /** Only pass log-safe fields. A broken translation must not change an operation's outcome. */
    public String resolve(String key, Object... fields) {
        try {
            return messages.getMessage(key, fields, locale);
        } catch (NoSuchMessageException | IllegalArgumentException invalidMessage) {
            return key + " " + Arrays.toString(fields);
        }
    }
}
