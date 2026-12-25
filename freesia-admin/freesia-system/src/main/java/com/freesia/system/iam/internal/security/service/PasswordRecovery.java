package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.api.OperationError;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.availability.service.ValkeyAvailability;
import com.freesia.system.iam.internal.security.dto.SecurityChange;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.verification.dto.AccessPolicyError;
import com.freesia.system.iam.internal.verification.service.AccessPolicy;
import com.freesia.system.notification.api.MailAvailability;
import com.freesia.system.notification.api.MailSource;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

@Component
public class PasswordRecovery {
    private final AccessPolicy policy;
    private final MailAvailability mail;
    private final ValkeyAvailability valkey;
    private final SecurityQueries queries;
    private final SecurityActions actions;
    private final EmailCodes codes;
    private final PasswordChanges changes;

    public PasswordRecovery(AccessPolicy policy, MailAvailability mail, ValkeyAvailability valkey, SecurityQueries queries,
                            SecurityActions actions, EmailCodes codes, PasswordChanges changes) {
        this.policy = policy;
        this.mail = mail;
        this.valkey = valkey;
        this.queries = queries;
        this.actions = actions;
        this.codes = codes;
        this.changes = changes;
    }

    private String availableEmail(String input) {
        if (!policy.enabled()) throw new ApiException(AccessPolicyError.RECOVERY_DISABLED);
        valkey.requireAvailable();
        return SecurityEmails.normalizeEmail(input);
    }

    private long lockRecoveryGeneration(SecurityRecord current, String email) {
        long generation = policy.lockEnabled();
        if (!email.equals(current.state().securityEmail()) || current.state().emailVerifiedAt() == null)
            throw invalid();
        return generation;
    }

    public void send(String input, MailSource source) {
        String email = availableEmail(input);
        // Report global delivery outages before looking up an address. An issued code needs no sender.
        if (!mail.available()) throw new ApiException(SecurityError.RECOVERY_MAIL_UNAVAILABLE);
        var account = queries.recoveryAccount(email);
        if (account.isEmpty()) return;
        try {
            var pending = actions.runAnonymous(account.get(), "iam:security:recovery-send", source.traceId(),
                    current -> codes.prepareRecovery(current, email, lockRecoveryGeneration(current, email)));
            codes.deliver(pending, source);
        } catch (ApiException failure) {
            // A public response cannot disclose mailbox eligibility, cooldown or provider outcome.
            if (failure.errorCode() == AccessPolicyError.RECOVERY_DISABLED || failure.errorCode() == CommonErrorCode.SERVICE_UNAVAILABLE
                    || failure.errorCode() == OperationError.UNCONFIRMED)
                throw failure;
        } catch (DataAccessException | TransactionException unavailable) {
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    public SecurityChange reset(SecurityInputs.Reset input, MailSource source) {
        String email = availableEmail(input.email());
        PasswordChanges.validatePassword(input.newPassword(), input.confirmPassword());
        var owner = queries.recoveryAccount(email).orElseThrow(PasswordRecovery::invalid);
        SecurityRecord account;
        try {
            account = actions.runAnonymous(owner, "iam:security:password-recovery", source.traceId(), current -> {
                codes.verifyRecovery(current, email, input.code(), lockRecoveryGeneration(current, email));
                changes.replaceRecoveredPassword(current, input.newPassword());
                return current;
            });
        } catch (ApiException failure) {
            if (failure.errorCode() == IamErrorCode.SESSION_INVALID || failure.errorCode() == SecurityError.CODE_EXHAUSTED
                    || failure.errorCode() == SecurityError.VERIFICATION_FAILED) throw invalid();
            if (failure.errorCode() == CommonErrorCode.SERVICE_UNAVAILABLE || failure.errorCode() == SecurityError.STATE_CHANGED
                    || failure.errorCode() == OperationError.UNCONFIRMED)
                throw new ApiException(SecurityError.RECOVERY_UNCERTAIN);
            throw failure;
        } catch (RuntimeException uncertain) {
            // The one-time proof and any revoked sessions stay spent, including after an unknown commit result.
            throw new ApiException(SecurityError.RECOVERY_UNCERTAIN);
        }
        return changes.passwordChanged(account, source);
    }

    private static ApiException invalid() { return new ApiException(SecurityError.VERIFICATION_FAILED); }
}
