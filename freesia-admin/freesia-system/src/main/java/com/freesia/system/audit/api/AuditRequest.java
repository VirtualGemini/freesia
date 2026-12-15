package com.freesia.system.audit.api;

import com.freesia.common.audit.ClientOrigin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Server-side, request-scoped observations. Never trust a client-provided session id. */
public final class AuditRequest {
    private AuditRequest() {}
    private static final String SUBJECT = AuditRequest.class.getName() + ".subject";
    private static final String ORIGIN = AuditRequest.class.getName() + ".origin";

    public static void authenticated(AuditAuthority.Subject subject) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            attrs.getRequest().setAttribute(SUBJECT, subject);
        }
    }

    public static AuditAuthority.Subject subject(HttpServletRequest request) {
        return (AuditAuthority.Subject) request.getAttribute(SUBJECT);
    }

    public static ClientOrigin origin(HttpServletRequest request) {
        return (ClientOrigin) request.getAttribute(ORIGIN);
    }

    public static void origin(HttpServletRequest request, ClientOrigin origin) {
        request.setAttribute(ORIGIN, origin);
    }
}
