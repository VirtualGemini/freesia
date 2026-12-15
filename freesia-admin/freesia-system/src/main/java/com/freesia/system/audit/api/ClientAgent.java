package com.freesia.system.audit.api;

import java.util.Locale;
import java.util.regex.Pattern;

/** Only the three known categories may cross the log API boundary, including for pre-classification rows. */
public record ClientAgent(String browser, String os, String device) {
    private static final Pattern STORED = Pattern.compile(
            "(Edge|Firefox|Chrome|Safari|IE|Unknown)/(Windows|Android|iOS|macOS|Linux|Unknown)/(Mobile|Tablet|Desktop|Unknown)");

    public static String encode(String header) {
        if (header == null || header.isBlank()) return null;
        var agent = classify(header);
        return agent.browser + "/" + agent.os + "/" + agent.device;
    }

    public static ClientAgent read(String stored) {
        if (stored == null || stored.isBlank()) return new ClientAgent(null, null, null);
        var match = STORED.matcher(stored);
        if (match.matches()) return new ClientAgent(match.group(1), match.group(2), match.group(3));
        return classify(stored);
    }

    private static ClientAgent classify(String agent) {
        String ua = agent.substring(0, Math.min(512, agent.length())).toLowerCase(Locale.ROOT);
        return new ClientAgent(browser(ua), os(ua), device(ua));
    }

    private static String browser(String ua) {
        if (ua.contains("edg/") || ua.contains("edga/") || ua.contains("edgios/")) return "Edge";
        if (ua.contains("firefox/")) return "Firefox";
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
        if (ua.contains("mobile") || ua.contains("iphone") || ua.contains("android")) return "Mobile";
        if (ua.contains("ipad") || ua.contains("tablet")) return "Tablet";
        return ua.contains("mozilla/") ? "Desktop" : "Unknown";
    }
}
