package com.freesia.system.audit.internal.login.service;

import com.freesia.common.audit.LoginAudit;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.AuditAuthority.Subject;
import com.freesia.system.audit.api.AuditRequest;
import com.freesia.system.audit.internal.login.mapper.LoginAuditWrites;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class RecordLoginAudit {
    private final LoginAuditWrites writes;
    private final AuditAuthority authority;
    public RecordLoginAudit(LoginAuditWrites writes, AuditAuthority authority) {
        this.authority = authority;
        this.writes = writes;
    }

    @EventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void login(LoginAudit event) {
        var identity = event.accountId() == null ? null : authority.snapshot(event.accountId());
        var subject = new Subject(event.accountId(), identity == null ? null : identity.username(),
                identity == null ? null : identity.organizationId(), event.sessionId());
        int rows = writes.insertLogin(event, subject);
        if (rows != 1 && !"LOGOUT".equals(event.eventType())) {
            throw new IllegalStateException("Missing login audit");
        }
        if (event.success()) AuditRequest.authenticated(subject);
    }
}
