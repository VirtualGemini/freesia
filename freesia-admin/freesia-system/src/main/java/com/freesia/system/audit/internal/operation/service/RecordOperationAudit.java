package com.freesia.system.audit.internal.operation.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.AuditOrigins;
import com.freesia.system.audit.api.AuditRequest;
import com.freesia.system.audit.api.Creator;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationContext;
import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.system.audit.internal.operation.dto.OperationContexts;
import com.freesia.system.audit.internal.operation.mapper.OperationAuditWrites;
import org.springframework.dao.DataRetrievalFailureException;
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
    private final OperationReceipts receipts;

    public RecordOperationAudit(OperationAuditWrites writes, AuditAuthority authority, AuditOrigins origins,
                                OperationReceipts receipts) {
        this.receipts = receipts;
        this.authority = authority;
        this.origins = origins;
        this.writes = writes;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void inTransaction(OperationAudit fact) {
        inTransaction(fact, null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void inTransaction(OperationAudit fact, OperationContext context) {
        if (!fact.success() && fact.correlationId() == null) {
            throw new IllegalArgumentException("An uncorrelated failure must be recorded independently");
        }
        record(fact, context);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failureIndependently(OperationAudit rejection) {
        if (rejection.success() || rejection.correlationId() != null) {
            throw new IllegalArgumentException("A success or receipt must join its business transaction");
        }
        record(rejection, null);
    }

    private void record(OperationAudit event, OperationContext context) {
        var request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
                ? attrs.getRequest() : null;
        Long elapsed = OperationTimer.elapsed(request);
        var subject = request == null ? null : AuditRequest.subject(request);
        if (event.actorId() == null) subject = null;
        else if (subject == null || !event.actorId().equals(subject.accountId())) {
            subject = authority.snapshot(event.actorId());
        }
        var creator = event.actorId() == null ? Creator.SYSTEM : Creator.from(subject);
        int rows = writes.insertOperation(event, subject, request == null ? null : origins.from(request), elapsed, creator,
                OperationContexts.encode(event.targetType(), context));
        if (event.correlationId() == null) {
            if (rows != 1) throw new IllegalStateException("Missing operation audit");
        } else if (!receipts.confirms(event.correlationId(), event.action(), event.outcomeCode())) {
            // ON CONFLICT can mean an idempotent retry, a different outcome, or a suppressed insert.
            throw new DataRetrievalFailureException("Missing or conflicting operation receipt");
        }
    }
}
