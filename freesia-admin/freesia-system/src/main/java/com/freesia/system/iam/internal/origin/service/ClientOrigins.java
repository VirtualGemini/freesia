package com.freesia.system.iam.internal.origin.service;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.system.audit.api.AuditOrigins;
import com.freesia.system.audit.api.AuditRequest;
import com.freesia.system.audit.api.ClientAgent;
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
        var origin = new ClientOrigin(ip, MDC.get("traceId"), ClientAgent.encode(agent), locations.resolve(ip));
        AuditRequest.origin(request, origin);
        return origin;
    }
}
