package com.freesia.system.iam.internal.security.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationTransactions;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.identity.query.IdentityQueries;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;

/** Personal writes share the existing account row lock and commit their successful audit together. */
@Component
public class SecurityActions {
    private final RuntimeLogMessages logs;
    private final IdentityQueries accounts;
    private final SecurityQueries security;
    private final Sessions sessions;
    private final OperationAudits operations;
    private final OperationTransactions commands;
    private final TransactionTemplate transaction;
    public SecurityActions(IdentityQueries accounts, SecurityQueries security, Sessions sessions,
                           OperationAudits operations, OperationTransactions commands, PlatformTransactionManager transactions,
                           RuntimeLogMessages logs) {
        this.logs = logs;
        this.accounts = accounts; this.security = security; this.sessions = sessions; this.operations = operations;
        this.commands = commands;
        transaction = new TransactionTemplate(transactions);
    }
    public <T> T run(UUID owner, String access, String action, String trace, Function<SecurityRecord, T> work) {
        return execute(owner, owner, access, action, trace, work);
    }

    <T> T runAnonymous(UUID owner, String action, String trace, Function<SecurityRecord, T> work) {
        return execute(null, owner, null, action, trace, work);
    }

    private <T> T execute(UUID actor, UUID owner, String access, String action, String trace,
                          Function<SecurityRecord, T> work) {
        return commands.execute(transaction, action, command -> {
            var locked = accounts.lock(owner);
            if (!locked.enabled() || locked.deleted()) throw new ApiException(IamErrorCode.SESSION_INVALID);
            if (actor != null && (access == null || !actor.equals(sessions.authenticate(access)))) {
                throw new ApiException(IamErrorCode.SESSION_INVALID);
            }
            T result = work.apply(security.record(owner));
            operations.inTransaction(new OperationAudit(actor, action, "account", owner.toString(),
                    true, "OK", trace, Instant.now(), command, null));
            return result;
        }, failure -> {
            RuntimeException error = failure instanceof DataIntegrityViolationException
                    ? new ApiException(SecurityError.STATE_CHANGED) : failure;
            try {
                operations.failureIndependently(new OperationAudit(actor, action, "account", owner.toString(), false,
                        OperationAudit.failure(error), trace, Instant.now()));
            } catch (RuntimeException ignored) {
                LoggerFactory.getLogger(SecurityActions.class).error(
                        logs.resolve("iam.message.log.security-audit-failed", action));
            }
            return error;
        });
    }
}
