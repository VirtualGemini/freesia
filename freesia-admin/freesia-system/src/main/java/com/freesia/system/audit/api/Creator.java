package com.freesia.system.audit.api;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

/** Insert-only snapshot. Never derive the creator from the target account or a submitted username. */
public record Creator(UUID id, String name) {
    public static final Creator SYSTEM = new Creator(null, "System");

    public static Creator from(AuditAuthority.Subject subject) {
        return subject == null || subject.accountId() == null || subject.username() == null
                ? SYSTEM : new Creator(subject.accountId(), subject.username());
    }

    public static Creator current() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
                ? from(AuditRequest.subject(attrs.getRequest())) : SYSTEM;
    }
}
