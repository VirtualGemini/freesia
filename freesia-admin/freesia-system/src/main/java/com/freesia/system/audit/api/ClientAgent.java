package com.freesia.system.audit.api;

import java.util.Locale;
import java.util.regex.Pattern;

/** Reads both User-Agent snapshots and the older browser/OS/device triples. */
public record ClientAgent(String browser, String os, String device) {
    private static final int MAX_LENGTH = 512;
    // Accept product versions and platform comments, not free-form text or embedded credentials.
    private static final String PRODUCT = "[A-Za-z][A-Za-z0-9_.-]*/[0-9][A-Za-z0-9._+-]*";
    private static final Pattern DESCRIPTION = Pattern.compile(
            PRODUCT + "(?: +(?:Mobile|Tablet|" + PRODUCT + "|\\([A-Za-z0-9 ._,;:+/\\-]*\\)))*|node|undici");
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)authorization|cookie|bearer|password|passwd|secret|token|api[-_ ]?key|access[-_ ]?key|otp|signature");
    private static final Pattern STORED = Pattern.compile(
            "(Edge|Firefox|Chrome|Safari|IE|Unknown)/(Windows|Android|iOS|macOS|Linux|Unknown)/(Mobile|Tablet|Desktop|Unknown)");

    public static String encode(String header) {
        if (header == null || header.isBlank()) return null;
        String value = header.substring(0, Math.min(MAX_LENGTH, header.length())).strip();
        if (forDetail(value) != null) return value;
        var agent = classify(value);
        return agent.browser + "/" + agent.os + "/" + agent.device;
    }

    /** Legacy rows may predate the write-side checks. Never synthesize a header from categories. */
    public static String forDetail(String stored) {
        if (stored == null || stored.length() > MAX_LENGTH || !DESCRIPTION.matcher(stored).matches()
                || SENSITIVE.matcher(stored).find()) return null;
        return stored;
    }

    public static ClientAgent read(String stored) {
        if (stored == null || stored.isBlank()) return new ClientAgent(null, null, null);
        var match = STORED.matcher(stored);
        if (match.matches()) return new ClientAgent(match.group(1), match.group(2), match.group(3));
        return classify(stored);
    }

    private static ClientAgent classify(String agent) {
        String ua = agent.substring(0, Math.min(MAX_LENGTH, agent.length())).toLowerCase(Locale.ROOT);
        return new ClientAgent(browser(ua), os(ua), device(ua));
    }

    private static String browser(String ua) {
        if (ua.contains("edg/") || ua.contains("edga/") || ua.contains("edgios/")) return "Edge";
        if (ua.contains("firefox/") || ua.contains("fxios/")) return "Firefox";
        if (ua.contains("chrome/") || ua.contains("crios/")) return "Chrome";
        if (ua.contains("safari/") && !ua.contains("chrome/")) return "Safari";
        if (ua.contains("msie") || ua.contains("trident")) return "IE";
        return "Unknown";
    }

    private static String os(String ua) {
        if (ua.contains("windows")) return "Windows";
        if (ua.contains("android")) return "Android";
        if (ua.contains("iphone") || ua.contains("ipad")) return "iOS";
        if (ua.contains("mac os x")) return "macOS";
        if (ua.contains("linux")) return "Linux";
        return "Unknown";
    }

    private static String device(String ua) {
        if (ua.contains("ipad") || ua.contains("tablet") || ua.contains("android") && !ua.contains("mobile")) return "Tablet";
        if (ua.contains("mobile") || ua.contains("iphone")) return "Mobile";
        return ua.contains("mozilla/") ? "Desktop" : "Unknown";
    }
}
