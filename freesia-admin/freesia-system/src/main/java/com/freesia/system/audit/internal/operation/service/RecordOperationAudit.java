package com.freesia.system.audit.internal.operation.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.AuditOrigins;
import com.freesia.system.audit.api.AuditRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import com.freesia.system.audit.internal.operation.mapper.OperationAuditWrites;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class RecordOperationAudit {
    private final OperationAuditWrites writes;
    private final TransactionTemplate independent;

    private final AuditAuthority authority;
    private final AuditOrigins origins;

    public RecordOperationAudit(OperationAuditWrites writes, PlatformTransactionManager transactions,
                                AuditAuthority authority, AuditOrigins origins) {
        this.authority = authority;
        this.origins = origins;
        this.writes = writes;
        independent = new TransactionTemplate(transactions);
        independent.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
    }

    @EventListener
    public void operation(OperationAudit event) {
        if (event.success() || event.correlationId() != null) {
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("Successful operation audit requires the business transaction");
            }
            record(event);
        } else {
            independent.executeWithoutResult(status -> record(event));
        }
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
