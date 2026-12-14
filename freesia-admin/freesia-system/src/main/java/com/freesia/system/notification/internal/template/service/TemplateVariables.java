package com.freesia.system.notification.internal.template.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;

import org.springframework.context.support.DefaultMessageSourceResolvable;

import java.math.BigInteger;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Single-pass {{key}} substitution, adapted from the original template renderer. */
final class TemplateVariables {
    static final int BODY_LIMIT = 512 * 1024;
    private static final Pattern VARIABLE_PATTERN = Pattern.compile("\\{\\{ *([a-zA-Z0-9_]+) *}}");
    static final List<String> ALL = List.of("username", "code", "validityMinutes", "appName");
    static final Map<String, Object> SAMPLE = Map.of("username", "User", "code", "012345", "appName", "Freesia", "validityMinutes", 7);
    private final Map<String, String> values = new HashMap<>();
    private final Set<String> allowed;

    TemplateVariables(MailPurpose purpose, Map<String, ?> supplied) {
        allowed = purpose.isCode() ? Set.copyOf(ALL) : Set.of("username", "appName");
        if (supplied != null) for (var entry : ((Map<?, ?>) supplied).entrySet()) {
            if (!(entry.getKey() instanceof String key) || !allowed.contains(key)) throw invalid("VARIABLE_NAME");
            Object value = entry.getValue();
            if (key.equals("validityMinutes")) {
                if (!(value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte || value instanceof BigInteger))
                    throw invalid("VARIABLE_TYPE");
                if (value instanceof BigInteger n && n.bitLength() > 4L * BODY_LIMIT) throw invalid("BODY_SIZE");
                if (value instanceof BigInteger n ? n.signum() <= 0 : ((Number)value).longValue() <= 0) throw invalid("VARIABLE_TYPE");
                values.put(key, value.toString());
            } else if (value instanceof String text && hasText(text)) values.put(key, text);
            else throw invalid("VARIABLE_TYPE");
        }
    }
    static Map<String, ?> sample(MailPurpose purpose) {
        return purpose.isCode() ? SAMPLE : Map.of("username", SAMPLE.get("username"), "appName", SAMPLE.get("appName"));
    }
    static boolean hasText(String s) {
        return s != null && s.codePoints().anyMatch(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c));
    }
    // Retain the category in the exception; resolve the explanation only at the HTTP boundary.
    private static DefaultMessageSourceResolvable reason(String category) {
        String key = "notification.message.template." + category.toLowerCase(Locale.ROOT).replace('_', '-');
        return new DefaultMessageSourceResolvable(new String[] {key}) {
            @Override public String toString() { return category; }
        };
    }
    static ApiException invalid(String category) { return new ApiException(MailErrorCode.TEMPLATE_INVALID, reason(category)); }
    static ApiException unsafe(String category) { return new ApiException(MailErrorCode.TEMPLATE_CONTENT_UNSAFE, reason(category)); }
    static void noPlaceholder(String source) {
        if (source.contains("{{") || source.contains("}}")) throw unsafe("VARIABLE_CONTEXT");
    }
    static void subjectText(String s) {
        if (!hasText(s)) throw invalid("SUBJECT_REQUIRED");
        if (s.codePoints().anyMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029)) throw unsafe("SUBJECT_CONTROL");
    }

    String substitute(String template, Set<String> referenced, int remaining, String sizeCategory) {
        Matcher matcher = VARIABLE_PATTERN.matcher(template);
        StringBuilder result = new StringBuilder();
        int end = 0;
        while (matcher.find()) {
            if (malformed(template.substring(end, matcher.start())) || (matcher.start() > 0 && template.charAt(matcher.start() - 1) == '{')
                    || (matcher.end() < template.length() && template.charAt(matcher.end()) == '}')) throw invalid("VARIABLE_SYNTAX");
            String key = matcher.group(1);
            if (!allowed.contains(key)) throw invalid("VARIABLE_NAME");
            String value = values.get(key);
            if (value == null) throw invalid("VARIABLE_MISSING");
            referenced.add(key);
            if ((long)result.length() + matcher.start() - end + value.length() > remaining) throw invalid(sizeCategory);
            result.append(template, end, matcher.start()).append(value);
            end = matcher.end();
        }
        if (malformed(template.substring(end))) throw invalid("VARIABLE_SYNTAX");
        if ((long)result.length() + template.length() - end > remaining) throw invalid(sizeCategory);
        result.append(template, end, template.length());
        return result.toString();
    }
    private static boolean malformed(String literal) { return literal.contains("{{") || literal.contains("}}"); }
}
