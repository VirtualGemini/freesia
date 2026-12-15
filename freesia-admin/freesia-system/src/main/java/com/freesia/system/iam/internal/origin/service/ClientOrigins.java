package com.freesia.system.iam.internal.origin.service;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.system.audit.api.AuditOrigins;
import com.freesia.system.audit.api.AuditRequest;
import java.util.Locale;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import com.freesia.framework.web.servlet.ClientIpResolver;

@Component
public class ClientOrigins implements AuditOrigins {
    private final ClientIpResolver clients;
    private final OfflineLocations locations;
    public ClientOrigins(ClientIpResolver clients, OfflineLocations locations) {
        this.clients = clients; this.locations = locations;
    }
    public ClientOrigin from(HttpServletRequest request) {
        var existing = AuditRequest.origin(request);
        if (existing != null) return existing;
        String agent = request.getHeader("User-Agent");
        String ip = clients.resolve(request);
        var origin = new ClientOrigin(ip, MDC.get("traceId"), classify(agent), locations.resolve(ip));
        AuditRequest.origin(request, origin);
        return origin;
    }

    // Persist only recognized categories, never free-form header values.
    private static String classify(String agent) {
        if (agent == null || agent.isBlank()) return null;
        String ua = agent.substring(0, Math.min(512, agent.length())).toLowerCase(Locale.ROOT);
        return browser(ua) + "/" + os(ua) + "/" + device(ua);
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
        return "Desktop";
    }
}
