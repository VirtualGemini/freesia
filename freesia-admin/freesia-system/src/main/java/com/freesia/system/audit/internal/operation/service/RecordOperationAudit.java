package com.freesia.system.audit.internal.operation.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.AuditOrigins;
import com.freesia.system.audit.api.AuditRequest;
import com.freesia.system.audit.api.Creator;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.internal.operation.mapper.OperationAuditWrites;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
public class RecordOperationAudit implements OperationAudits {
    private final OperationAuditWrites writes;
    private final AuditAuthority authority;
    private final AuditOrigins origins;

    public RecordOperationAudit(OperationAuditWrites writes, AuditAuthority authority, AuditOrigins origins) {
        this.authority = authority;
        this.origins = origins;
        this.writes = writes;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void inTransaction(OperationAudit fact) {
        if (!fact.success() && fact.correlationId() == null) {
            throw new IllegalArgumentException("An uncorrelated failure must be recorded independently");
        }
        record(fact);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failureIndependently(OperationAudit rejection) {
        if (rejection.success() || rejection.correlationId() != null) {
            throw new IllegalArgumentException("A success or receipt must join its business transaction");
        }
        record(rejection);
    }

    private void record(OperationAudit event) {
        var request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
                ? attrs.getRequest() : null;
        Long elapsed = OperationTimer.elapsed(request);
        var subject = request == null ? null : AuditRequest.subject(request);
        if (event.actorId() == null) subject = null;
        else if (subject == null || !event.actorId().equals(subject.accountId())) {
            subject = authority.snapshot(event.actorId());
        }
        var creator = event.actorId() == null ? Creator.SYSTEM : Creator.from(subject);
        int rows = writes.insertOperation(event, subject, request == null ? null : origins.from(request), elapsed, creator);
        if (rows != 1 && event.correlationId() == null) throw new IllegalStateException("Missing operation audit");
    }
}
