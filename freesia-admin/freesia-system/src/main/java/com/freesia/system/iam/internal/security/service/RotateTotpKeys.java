package com.freesia.system.iam.internal.security.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.iam.api.TotpKeyRotation;
import com.freesia.system.iam.internal.identity.query.IdentityQueries;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Explicit operations entry point only; reads/login never opportunistically rewrite ciphertexts. */
@Component
public class RotateTotpKeys implements TotpKeyRotation {
    private final RuntimeLogMessages logs;
    private final SecurityQueries queries;
    private final IdentityQueries accounts;
    private final SecurityWrites writes;
    private final TotpSecrets secrets;
    private final OperationAudits operations;
    private final TransactionTemplate transaction;
    public RotateTotpKeys(SecurityQueries queries, IdentityQueries accounts, SecurityWrites writes,
                          TotpSecrets secrets, OperationAudits operations, PlatformTransactionManager transactions,
                          RuntimeLogMessages logs) {
        this.logs = logs;
        this.queries = queries; this.accounts = accounts; this.writes = writes; this.secrets = secrets; this.operations = operations;
        transaction = new TransactionTemplate(transactions);
    }
    @Override
    public Result rotate(String fromVersion, String toVersion) {
        if (fromVersion == null || toVersion == null || fromVersion.equals(toVersion)
                || !Objects.equals(toVersion, secrets.currentVersion())) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        secrets.validateVersion(fromVersion); secrets.validateVersion(toVersion);
        UUID cursor = null;
        long rotated = 0;
        while (true) {
            var candidates = queries.rotationCandidates(fromVersion, cursor, 100);
            if (candidates.isEmpty()) break;
            for (UUID account : candidates) {
                try {
                    Boolean changed = transaction.execute(status -> {
                        accounts.lock(account);
                        var current = queries.encryptedBinding(account);
                        if (current.isEmpty() || !fromVersion.equals(current.get().keyVersion())) return false;
                        var binding = current.get();
                        String plain = secrets.decrypt(account, fromVersion, binding.cipher());
                        var replacement = secrets.encrypt(account, plain);
                        if (!toVersion.equals(replacement.version())
                                || writes.rotateKey(account, binding.binding(), fromVersion, toVersion, replacement.cipher()) != 1)
                            throw new ApiException(CommonErrorCode.CONFLICT);
                        operations.inTransaction(new OperationAudit(null, "iam:security:rotate-totp-key", "account",
                                account.toString(), true, "OK", null, Instant.now()));
                        return true;
                    });
                    if (Boolean.TRUE.equals(changed)) rotated++;
                } catch (RuntimeException failure) {
                    // Record failure independently after this account's transaction has ended.
                    try {
                        operations.failureIndependently(new OperationAudit(null, "iam:security:rotate-totp-key", "account",
                                account.toString(), false,
                                OperationAudit.failure(failure),
                                null, Instant.now()));
                    } catch (RuntimeException auditFailure) {
                        org.slf4j.LoggerFactory.getLogger(RotateTotpKeys.class)
                                .error(logs.resolve("iam.message.log.rotation-audit-failed", account));
                    }
                    throw failure;
                }
            }
            cursor = candidates.getLast();
        }
        return new Result(rotated, queries.keyVersionCount(fromVersion));
    }
}
