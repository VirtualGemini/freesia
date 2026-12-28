package com.freesia.system.brand.internal.settings.dto;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;

import java.net.URI;
import java.time.Year;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public record BrandChange(Integer revision, Map<String, String> fields, Map<String, String> images) {
    private static final Set<String> LOCALIZED = Set.of("product", "system", "description", "title", "meta",
            "introduction", "subtitle");
    private static final Set<String> LINKS = Set.of("website", "repository", "docs", "copyrightUrl");

    public static void apply(Map<String, String> values, String key, String raw) {
        if (raw == null || raw.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        String value = raw.strip();
        String base = key.replaceFirst("(Zh|En)$", "");
        if (LOCALIZED.contains(base) || key.equals("headline") || key.equals("tagline")) {
            if (value.length() > 120 || value.contains("{{") || value.contains("}}")
                    || value.contains("\u2028") || value.contains("\u2029")
                    || base.equals("product") && value.contains(":")) throw invalid();
            if (key.equals("tagline")) {
                if (!value.matches("[ -~·‘’“”–—…]*")) throw invalid();
                value = value.toUpperCase(Locale.ROOT);
            }
            if (key.equals("headline")) {
                // Only retire older translations when the shared title is explicitly edited.
                values.remove("headlineZh");
                values.remove("headlineEn");
            }
        } else if (LINKS.contains(key)) {
            if (!value.isEmpty()) validateLink(value);
        } else if (!switch (key) {
            case "lightColor", "darkColor" -> value.isEmpty() || value.matches("#[A-Fa-f0-9]{6}");
            case "showDecorations", "showFooter", "showSubtitle", "showTagline" -> value.isEmpty() || Set.of("true", "false").contains(value);
            case "year" -> value.isEmpty() || value.matches("[12][0-9]{3}") && Integer.parseInt(value) <= Year.now().getValue();
            case "icp", "police", "copyright" -> value.length() <= 120;
            default -> false;
        }) throw invalid();
        if (value.isEmpty() && !LINKS.contains(key)) values.remove(key);
        else values.put(key, value);
    }

    private static void validateLink(String value) {
        URI url;
        try { url = URI.create(value); } catch (IllegalArgumentException malformed) { throw invalid(); }
        if (value.length() > 2048 || url.getHost() == null || url.getUserInfo() != null
                || !("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme()))) throw invalid();
    }

    public static ApiException invalid() { return new ApiException(CommonErrorCode.BAD_REQUEST); }
    @Override public String toString() { return "BrandChange[revision=" + revision + "]"; }
}
