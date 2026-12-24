package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.security.dto.EmailCodeResult;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailSource;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class LoginCodes {
    private final SecurityActions actions;
    private final SecurityProofs proofs;
    private final EmailCodes codes;

    public LoginCodes(SecurityActions actions, SecurityProofs proofs, EmailCodes codes) {
        this.actions = actions;
        this.proofs = proofs;
        this.codes = codes;
    }

    /** Auth challenges are checked again under the same lock that captures the code's generation. */
    public EmailCodeResult sendLoginFactorCode(String challenge, MailSource source) {
        var candidate = proofs.peek(challenge);
        if (!"LOGIN".equals(candidate.purpose())) throw new ApiException(SecurityError.PROOF_INVALID);
        var pending = actions.runAnonymous(candidate.account(), "iam:security:login-factor-send", source.traceId(), current -> {
            proofs.require(challenge, current, "LOGIN");
            if (!current.state().emailMfa() || current.state().emailVerifiedAt() == null)
                throw new ApiException(SecurityError.FACTOR_UNAVAILABLE);
            return codes.prepare(current, current.state().securityEmail(), "LOGIN", MailPurpose.LOGIN_MFA_CODE);
        });
        return codes.deliver(pending, source);
    }

    /** Called by auth after its neutral eligibility check. Does not establish a session. */
    public EmailCodeResult sendDirectLogin(UUID owner, MailSource source) {
        var pending = actions.runAnonymous(owner, "iam:security:email-login-send", source.traceId(), current -> {
            if (!current.state().emailLoginEligible())
                throw new ApiException(SecurityError.FACTOR_UNAVAILABLE);
            return codes.prepare(current, current.state().securityEmail(), "DIRECT_LOGIN", MailPurpose.LOGIN_CODE);
        });
        return codes.deliver(pending, source);
    }

    /** LoginCompletion already locked the account and loaded this security snapshot. */
    public void verifyDirectLogin(SecurityRecord current, String normalizedEmail, String code) {
        if (!current.state().emailLoginEligible() || !normalizedEmail.equals(current.state().securityEmail()))
            throw new ApiException(SecurityError.PROOF_INVALID);
        codes.verify(current, normalizedEmail, "DIRECT_LOGIN", code);
    }
}
