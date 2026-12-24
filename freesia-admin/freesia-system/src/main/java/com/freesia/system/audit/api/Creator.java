package com.freesia.system.audit.api;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

/** Insert-only snapshot. Never derive the creator from the target account or a submitted username. */
public record Creator(UUID id, String name) {
    public static final Creator SYSTEM = new Creator(null, "System");

    public static Creator from(AuditAuthority.Subject subject) {
        if (subject == null || subject.accountId() == null || subject.username() == null || subject.username().isBlank()) {
            throw new IllegalStateException("Incomplete actor snapshot");
        }
        return new Creator(subject.accountId(), subject.username());
    }

    /** Resolve only a verified actor, never an operation target. System jobs opt into Creator.SYSTEM explicitly. */
    public static Creator forActor(AuditAuthority authority, UUID actor) {
        if (actor == null) throw new IllegalArgumentException("Missing actor");
        var subject = authority.snapshot(actor);
        if (subject == null || !actor.equals(subject.accountId())) throw new IllegalStateException("Missing actor snapshot");
        return from(subject);
    }

    public static Creator current() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
                ? fromRequest(AuditRequest.subject(attrs.getRequest())) : SYSTEM;
    }

    private static Creator fromRequest(AuditAuthority.Subject subject) {
        return subject == null ? SYSTEM : from(subject);
    }
}
