package com.freesia.system.notification.internal.management.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.system.notification.api.MailInputError;
import com.freesia.system.notification.api.MailSource;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

@Component
public final class MailAudit {
    private static final String TEST = "system:mail-account:test";
    private static final String RESULT = "mail:test:result";
    private static final Set<String> RESULTS = Set.of("SMTP_ACCEPTED", "NOT_ACCEPTED_TEMPORARY", "NOT_ACCEPTED_PERMANENT",
            "PARTIALLY_ACCEPTED", "ACCEPTANCE_UNKNOWN", "NOT_ATTEMPTED", "EXECUTION_UNCONFIRMED", "INTERRUPTED");
    private final TransactionTemplate independent;
    private final GlobalResourceAccess access;
    private final ApplicationEventPublisher events;
    private final OperationReceipts receipts;

    public MailAudit(PlatformTransactionManager transactions, GlobalResourceAccess access,
                     ApplicationEventPublisher events, OperationReceipts receipts) {
        independent = new TransactionTemplate(transactions);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.access = access;
        this.events = events;
        this.receipts = receipts;
    }

    public void trigger(UUID id, MailSource source, boolean test) {
        String action = test ? TEST : "mail:send:trigger";
        try {
            independent.executeWithoutResult(status -> {
                if (test) {
                    access.lockGrants(false);
                    access.requirePermission(source.actorId(), TEST);
                }
                fact(id, source, action, "TRIGGERED", true);
            });
        } catch (ApiException failure) { throw failure; }
        catch (RuntimeException uncertain) { throw new ApiException(MailErrorCode.PERSISTENCE_UNCONFIRMED); }
    }

    /** Never calls transport. On ambiguity read back on the primary before repeating the same fact. */
    public boolean testResult(UUID id, MailSource source, String safeResult) {
        if (!RESULTS.contains(safeResult)) throw new ApiException(MailInputError.INVALID_INPUT);
        for (int write = 0; write < 3; write++) {
            try {
                independent.executeWithoutResult(status -> fact(id, source, RESULT, safeResult, "SMTP_ACCEPTED".equals(safeResult)));
                return true;
            } catch (RuntimeException uncertain) {
                try { if (receipts.confirms(id, RESULT, safeResult)) return true; }
                catch (RuntimeException unavailable) { /* Unique audit fact makes the next bounded write idempotent. */ }
            }
        }
        return false;
    }

    private void fact(UUID id, MailSource source, String action, String outcome, boolean success) {
        events.publishEvent(new OperationAudit(source.actorId(), action, "MAIL_MESSAGE", id.toString(), success,
                outcome, source.traceId(), Instant.now(), id, source.clientIp()));
        if (!receipts.confirms(id, action, outcome)) throw new ApiException(MailErrorCode.PERSISTENCE_UNCONFIRMED);
    }
}
