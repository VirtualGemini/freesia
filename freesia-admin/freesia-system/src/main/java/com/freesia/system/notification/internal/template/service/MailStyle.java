package com.freesia.system.notification.internal.template.service;

import java.util.*;
import java.util.regex.Pattern;

import static com.freesia.system.notification.internal.template.service.TemplateVariables.unsafe;

/** Declaration-only email layout. No escaping, selectors, imports, URLs, custom properties or active functions. */
final class MailStyle {
    private static final Set<String> PROPERTIES = Set.of("font", "font-family", "font-weight", "font-style", "font-size", "line-height",
            "color", "background", "background-color", "text-align", "text-decoration", "letter-spacing", "vertical-align", "white-space",
            "border", "border-top", "border-right", "border-bottom", "border-left", "border-style", "border-color", "border-width", "border-radius",
            "border-collapse", "border-spacing", "padding", "padding-top", "padding-bottom", "padding-left", "padding-right",
            "margin", "margin-top", "margin-bottom", "margin-left", "margin-right", "display", "width", "max-width", "min-width", "height",
            "min-height", "max-height", "overflow", "overflow-x", "overflow-y", "visibility", "opacity", "word-break", "word-wrap", "overflow-wrap", "table-layout");
    private static final Pattern TOKENS = Pattern.compile("[a-z0-9 #%,.'\"-]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern RGB = Pattern.compile("rgba?\\( *[0-9.%]+ *(?:, *[0-9.%]+ *){2,3}\\)");
    private static final Pattern ZERO = Pattern.compile("(?:0+(?:\\.0+)?|\\.0+)(?:%|[a-z]+)?");
    private static final Set<String> HIDDEN = Set.of("none", "hidden", "collapse");
    private static final Set<String> SUBPIXEL = Set.of("font-size", "width", "height", "max-height", "max-width", "line-height");

    static Map<String, String> parse(String style) {
        Map<String, String> declarations = new HashMap<>();
        for (String declaration : style.split(";")) {
            if (declaration.isBlank()) continue;
            int colon = declaration.indexOf(':');
            if (colon < 1) throw unsafe("INLINE_STYLE");
            String key = declaration.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = declaration.substring(colon + 1).strip().toLowerCase(Locale.ROOT).replaceAll("[ \\t\\r\\n\\f]+", " ");
            if (value.endsWith("!important")) value = value.substring(0, value.length() - 10).stripTrailing();
            if (!PROPERTIES.contains(key) || !(TOKENS.matcher(value).matches() || RGB.matcher(value).matches())) throw unsafe("INLINE_STYLE");
            // Quotes may only delimit font family names. No quoted tokens in URL-capable properties.
            if ((value.contains("'") || value.contains("\"")) && !key.equals("font-family")) throw unsafe("INLINE_STYLE");
            if (declarations.putIfAbsent(key, value) != null) throw unsafe("AMBIGUOUS_STYLE");
        }
        return declarations;
    }

    static boolean hidden(Map<String, String> style) {
        if (HIDDEN.contains(style.getOrDefault("display", "")) || HIDDEN.contains(style.getOrDefault("visibility", ""))) return true;
        for (String key : SUBPIXEL) {
            String value = style.getOrDefault(key, "");
            if (ZERO.matcher(value).matches()) return true;
        }
        return ZERO.matcher(style.getOrDefault("opacity", "")).matches();
    }

    /** Only count an essential code/expiry witness in legible, uncomplicated layout. */
    static boolean uncertain(Map<String, String> style) {
        if (style.containsKey("font") || style.containsValue("transparent")) return true;
        if (style.containsKey("opacity") && !Set.of("1", "1.0", "100%").contains(style.get("opacity"))) return true;
        if (style.entrySet().stream().anyMatch(e -> e.getKey().startsWith("overflow") && Set.of("hidden", "clip").contains(e.getValue()))) return true;
        if (style.values().stream().anyMatch(v -> v.matches(".*(?:^| )-[.0-9].*"))) return true;
        String size = style.get("font-size");
        if (size != null && !size.matches("(?:[5-9]|[1-9][0-9]+)(?:px|pt)|(?:[1-9][0-9]*(?:\\.[0-9]+)?)(?:em|rem)|(?:[5-9][0-9]|[1-9][0-9]{2,})%|(?:small|medium|large|larger|x-large|xx-large)")) return true;
        return false;
    }

    private static final Map<String,String> COLORS = Map.ofEntries(Map.entry("white", "ffffff"), Map.entry("black", "000000"),
            Map.entry("red", "ff0000"), Map.entry("green", "008000"), Map.entry("blue", "0000ff"), Map.entry("yellow", "ffff00"),
            Map.entry("gray", "808080"), Map.entry("grey", "808080"), Map.entry("silver", "c0c0c0"), Map.entry("navy", "000080"),
            Map.entry("maroon", "800000"), Map.entry("purple", "800080"), Map.entry("teal", "008080"), Map.entry("orange", "ffa500"));
    static boolean contrasts(String foreground, String background) {
        double a = luminance(foreground), b = luminance(background);
        return a >= 0 && b >= 0 && (Math.max(a, b) + .05) / (Math.min(a, b) + .05) >= 1.5;
    }
    private static double luminance(String value) {
        String raw = value.strip().toLowerCase(Locale.ROOT);
        String hex = raw.startsWith("#") ? raw.substring(1) : COLORS.get(raw);
        int[] rgb = new int[3];
        if (hex != null && (hex.matches("[0-9a-f]{3}") || hex.matches("[0-9a-f]{6}"))) {
            for (int i = 0; i < 3; i++) rgb[i] = hex.length() == 3 ? Character.digit(hex.charAt(i), 16) * 17 : Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        } else if (raw.matches("rgb\\( *[0-9]{1,3} *, *[0-9]{1,3} *, *[0-9]{1,3} *\\)")) {
            var parts = raw.substring(4, raw.length() - 1).split(",");
            for (int i = 0; i < 3; i++) rgb[i] = Math.min(255, Integer.parseInt(parts[i].strip()));
        } else return -1;
        double result = 0;
        for (int i = 0; i < 3; i++) {
            double c = rgb[i] / 255d;
            result += (i == 0 ? .2126 : i == 1 ? .7152 : .0722) * (c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4));
        }
        return result;
    }
    private MailStyle() {}
}
