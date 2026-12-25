package com.freesia.system.audit.internal.login.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.audit.LoginAudit;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.AuditAuthority.Subject;
import com.freesia.system.audit.api.AuditRequest;
import com.freesia.system.audit.api.LoginAudits;
import com.freesia.system.audit.internal.login.mapper.LoginAuditWrites;
import com.freesia.system.audit.internal.login.query.LogoutReceipts;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class RecordLoginAudit implements LoginAudits {
    private final LoginAuditWrites writes;
    private final AuditAuthority authority;
    private final LogoutReceipts receipts;

    public RecordLoginAudit(LoginAuditWrites writes, AuditAuthority authority, LogoutReceipts receipts) {
        this.receipts = receipts;
        this.authority = authority;
        this.writes = writes;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependently(LoginAudit event) {
        var identity = event.accountId() == null ? null : authority.snapshot(event.accountId());
        var subject = new Subject(event.accountId(), identity == null ? null : identity.username(),
                identity == null ? null : identity.organizationId(), event.sessionId());
        // A failed credential check identifies a target, not an authenticated creator.
        var creator = event.success() ? Creator.from(subject) : Creator.SYSTEM;
        int rows = writes.insertLogin(event, subject, creator);
        // A skipped insert alone does not prove the same session was already logged out by this account.
        if (rows != 1 && !(rows == 0 && confirmedLogout(event))) {
            throw new DataRetrievalFailureException("Missing or conflicting login audit");
        }
        if (event.success()) AuditRequest.authenticated(subject);
    }

    private boolean confirmedLogout(LoginAudit event) {
        return "LOGOUT".equals(event.eventType()) && event.success() && "SUCCESS".equals(event.outcomeCode())
                && event.sessionId() != null && !event.sessionId().isBlank()
                && receipts.confirms(event.accountId(), event.sessionId());
    }
}
