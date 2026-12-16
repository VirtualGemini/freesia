package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.availability.service.ValkeyAvailability;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.verification.service.RecoveryPolicy;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailSource;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

@Component
public class PasswordRecovery {
    private final RecoveryPolicy policy;
    private final ValkeyAvailability valkey;
    private final SecurityQueries queries;
    private final SecurityActions actions;
    private final EmailCodes codes;
    private final PersonalSecurity security;

    public PasswordRecovery(RecoveryPolicy policy, ValkeyAvailability valkey, SecurityQueries queries,
                            SecurityActions actions, EmailCodes codes, PersonalSecurity security) {
        this.policy = policy;
        this.valkey = valkey;
        this.queries = queries;
        this.actions = actions;
        this.codes = codes;
        this.security = security;
    }

    private String availableEmail(String input) {
        if (!policy.available()) throw new ApiException(SecurityError.RECOVERY_DISABLED);
        valkey.requireAvailable();
        return PersonalSecurity.normalizeEmail(input);
    }

    private long check(SecurityRecord current, String email) {
        long generation = policy.lockAvailable();
        if (!email.equals(current.state().securityEmail()) || current.state().emailVerifiedAt() == null)
            throw invalid();
        return generation;
    }

    public void send(String input, MailSource source) {
        String email = availableEmail(input);
        var account = queries.recoveryAccount(email);
        if (account.isEmpty()) return;
        try {
            var pending = actions.run(account.get(), null, "iam:security:recovery-send", source.traceId(),
                    current -> codes.prepareRecovery(current, email, check(current, email)));
            codes.deliver(pending, source);
        } catch (ApiException failure) {
            // A public response cannot disclose mailbox eligibility, cooldown or provider outcome.
            if (failure.errorCode() == SecurityError.RECOVERY_DISABLED || failure.errorCode() == CommonErrorCode.SERVICE_UNAVAILABLE)
                throw failure;
        } catch (DataAccessException | TransactionException unavailable) {
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    public PersonalSecurity.Changed reset(SecurityInputs.Reset input, MailSource source) {
        String email = availableEmail(input.email());
        if (input.newPassword() == null || input.newPassword().isBlank() || !input.newPassword().equals(input.confirmPassword()))
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        var owner = queries.recoveryAccount(email).orElseThrow(PasswordRecovery::invalid);
        SecurityRecord account;
        try {
            account = actions.run(owner, null, "iam:security:password-recovery", source.traceId(), current -> {
                codes.verifyRecovery(current, email, input.code(), check(current, email));
                security.replacePassword(owner, input.newPassword());
                return current;
            });
        } catch (ApiException failure) {
            if (failure.errorCode() == SecurityError.RECOVERY_DISABLED) throw failure;
            if (failure.errorCode() == IamErrorCode.SESSION_INVALID || failure.errorCode() == SecurityError.CODE_EXHAUSTED
                    || failure.errorCode() == SecurityError.VERIFICATION_FAILED) throw invalid();
            throw new ApiException(SecurityError.RECOVERY_UNCERTAIN);
        } catch (RuntimeException uncertain) {
            // The one-time proof and any revoked sessions stay spent, including after an unknown commit result.
            throw new ApiException(SecurityError.RECOVERY_UNCERTAIN);
        }
        return new PersonalSecurity.Changed(true, true, codes.notify(account, email, MailPurpose.PASSWORD_CHANGED_NOTICE, source));
    }

    private static ApiException invalid() { return new ApiException(SecurityError.VERIFICATION_FAILED); }
}
