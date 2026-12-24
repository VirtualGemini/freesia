package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.audit.api.Creator;
import com.freesia.system.iam.internal.password.service.Passwords;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.token.service.TokenDigests;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Locale;
import java.util.UUID;

/** Shared by login and personal actions. Caller holds the account lock and applies the shared failure policy. */
@Component
public class Factors {
    private final SecurityQueries queries;
    private final SecurityWrites writes;
    private final Totp totp;
    private final TotpSecrets secrets;
    private final EmailCodes codes;
    private final Passwords passwords;

    public Factors(SecurityQueries queries, SecurityWrites writes, Totp totp, TotpSecrets secrets, EmailCodes codes,
                   Passwords passwords) {
        this.passwords = passwords;
        this.queries = queries; this.writes = writes; this.totp = totp; this.secrets = secrets; this.codes = codes;
    }

    void requirePassword(SecurityRecord current, String supplied) {
        if (supplied == null || supplied.isBlank() || passwords.verifyAndUpgrade(supplied, current.passwordHash()) == null)
            throw new ApiException(SecurityError.VERIFICATION_FAILED);
    }

    public long verify(UUID account, String factor, String code, String purpose) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Factor verification requires the caller's account-locked transaction");
        var current = queries.record(account);
        switch (factor == null ? "" : factor) {
            case "totp" -> {
                if (!current.state().totpEnabled()) throw unavailable();
                long step = totp.verify(secrets.decrypt(account, current.keyVersion(), current.cipher()), code);
                // During login the TOTP has been verified but the session is not active yet.
                var creator = new Creator(account, current.username());
                if (writes.consumeStep(current.state().bindingId(), step, creator) != 1)
                    throw new ApiException(SecurityError.CODE_REPLAYED);
            }
            case "recovery" -> {
                if (!"LOGIN".equals(purpose) || !current.state().totpEnabled()) throw unavailable();
                String normalized = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
                if (!normalized.matches("[A-Z0-9]{4}-[A-Z0-9]{4}")
                        || writes.consumeRecovery(current.state().bindingId(), TokenDigests.digest(normalized)) != 1)
                    throw new ApiException(SecurityError.VERIFICATION_FAILED);
            }
            case "email" -> {
                if (!current.state().emailMfa() || current.state().emailVerifiedAt() == null) throw unavailable();
                codes.verify(current, current.state().securityEmail(), purpose, code);
            }
            default -> throw unavailable();
        }
        return current.state().securityVersion();
    }
    private static ApiException unavailable() { return new ApiException(SecurityError.FACTOR_UNAVAILABLE); }
}
