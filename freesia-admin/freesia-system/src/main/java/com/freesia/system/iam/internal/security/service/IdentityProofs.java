package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.audit.api.OperationTransactions.RequiresConfirmedCommit;
import com.freesia.system.iam.internal.security.dto.EmailCodeResult;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class IdentityProofs {
    private final SecurityActions actions;
    private final SecurityProofs proofs;
    private final Factors factors;
    private final EmailCodes codes;

    public IdentityProofs(SecurityActions actions, SecurityProofs proofs, Factors factors, EmailCodes codes) {
        this.actions = actions;
        this.proofs = proofs;
        this.factors = factors;
        this.codes = codes;
    }

    public record ProofResult(String proofTicket, int expiresInSeconds) implements RequiresConfirmedCommit {
        @Override public String toString() { return "ProofResult[redacted]"; }
    }

    public void cancel(UUID owner, String access, String proof, String trace) {
        actions.run(owner, access, "iam:security:proof-cancel", trace, current -> {
            proofs.cancel(owner, proof); return true;
        });
    }

    public ProofResult verifyIdentity(UUID owner, String access, SecurityInputs.Proof input, String trace) {
        return actions.run(owner, access, "iam:security:identity-proof", trace, current -> {
            String purpose = input.purpose() == null ? "EMAIL_BIND" : input.purpose();
            if (!List.of("EMAIL_BIND", "PASSWORD_CHANGE").contains(purpose)) throw new ApiException(SecurityError.PROOF_INVALID);
            if ("PASSWORD_CHANGE".equals(purpose) || !current.state().hasFactor())
                factors.requirePassword(current, input.currentPassword());
            if (current.state().hasFactor()) factors.verify(current, input.factor(), input.code(), purpose);
            return new ProofResult(proofs.issue(current, purpose, null, null), SecurityProofs.TTL);
        });
    }

    public EmailCodeResult sendFactorCode(UUID owner, String access, String purpose, MailSource source) {
        if (purpose == null || !List.of("TOTP_ENABLE", "EMAIL_DISABLE", "EMAIL_BIND", "PASSWORD_CHANGE").contains(purpose))
            throw new ApiException(SecurityError.PROOF_INVALID);
        var pending = actions.run(owner, access, "iam:security:factor-send", source.traceId(), current -> {
            if (!current.state().emailMfa() || current.state().emailVerifiedAt() == null) throw new ApiException(SecurityError.FACTOR_UNAVAILABLE);
            return codes.prepare(current, current.state().securityEmail(), purpose, MailPurpose.SENSITIVE_OPERATION_CODE);
        });
        return codes.deliver(pending, source);
    }
}
