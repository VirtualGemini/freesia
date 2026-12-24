package com.freesia.system.audit.internal.location.service;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Localize a read-only projection, never the captured IP lookup or an archive. */
@Component
public class LocationLocalizer {
    public record Names(String country, String province, String city) {}

    private static final Set<String> COUNTRIES = Locale.getISOCountries(Locale.IsoCountryCode.PART1_ALPHA2);
    private static final Set<String> MISSING = Set.of("0", "unknown", "reserved", "n/a", "内网ip", "局域网");
    private final Map<String, Map<String, String>> places;

    public LocationLocalizer(JsonMapper json) throws IOException {
        try (var stream = new ClassPathResource("ip2region/names.json").getInputStream()) {
            places = json.readValue(stream, new TypeReference<>() {});
        }
    }

    public Names localize(String countryCode, Names raw) {
        return localize(countryCode, raw, LocaleContextHolder.getLocale());
    }

    public Map<String, Names> translations(String code, Names raw) {
        return Map.of("en", localize(code, raw, Locale.ENGLISH), "zh", localize(code, raw, Locale.SIMPLIFIED_CHINESE));
    }

    public Names current(Map<String, Names> translations) {
        return translations.getOrDefault(LocaleContextHolder.getLocale().getLanguage(), translations.get("zh"));
    }

    private Names localize(String countryCode, Names raw, Locale locale) {
        boolean chinese = !locale.getLanguage().equals("en");
        String code = clean(countryCode).toUpperCase(Locale.ROOT);
        if (code.isEmpty() && "中国".equals(raw.country())) code = "CN";
        String country = null;
        if (COUNTRIES.contains(code) || code.equals("XK")) {
            country = Locale.of("", code).getDisplayCountry(chinese ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH);
        }
        if (country == null || country.equals(code)) country = matching(clean(raw.country()), chinese);
        var names = places.getOrDefault(code, Map.of());
        String state = clean(raw.province());
        String town = clean(raw.city());
        String province = translate(state, state, names, chinese);
        // A city name alone is ambiguous even within the same country.
        String city = translate(town, state + "|" + town, names, chinese);
        if (province != null && (province.equals(city) || (code.equals("CN") && (province + "市").equals(city))
                || (code.equals("JP") && city != null && province.equals(city + "都")))) province = null;
        if (country != null && country.equals(province)) province = null;
        if (country != null && country.equals(city)) city = null;
        return new Names(country, province, city);
    }

    private static String clean(String value) {
        if (value == null) return "";
        String text = value.strip();
        return MISSING.contains(text.toLowerCase(Locale.ROOT)) ? "" : text;
    }

    private static String translate(String value, String key, Map<String, String> names, boolean chinese) {
        if (value.isEmpty()) return null;
        String original = matching(value, chinese);
        return original != null ? original : matching(names.get(key), chinese);
    }

    private static String matching(String value, boolean chinese) {
        if (value == null || value.isEmpty()) return null;
        boolean han = value.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
        return han == chinese ? value : null;
    }
}
