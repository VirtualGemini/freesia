package com.freesia.system.iam.internal.auth.service;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.common.audit.LoginAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.internal.auth.dto.LoginResult;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.security.service.Factors;
import com.freesia.system.iam.internal.security.service.PersonalSecurity;
import com.freesia.system.iam.internal.security.service.SecurityProofs;
import com.freesia.system.iam.internal.verification.service.VerificationFailures;
import com.freesia.system.notification.api.MailSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.UUID;

/** Old password-challenge/email-code flows adapted to the current single session issuer. */
@Component
public class FactorLogin {
    private final LoginCompletion completion;
    private final SecurityProofs proofs;
    private final SecurityQueries queries;
    private final Factors factors;
    private final PersonalSecurity security;
    private final VerificationFailures failures;
    private final ApplicationEventPublisher events;
    public FactorLogin(LoginCompletion completion, SecurityProofs proofs, SecurityQueries queries, Factors factors,
                       PersonalSecurity security, VerificationFailures failures, ApplicationEventPublisher events) {
        this.completion=completion; this.proofs=proofs; this.queries=queries; this.factors=factors;
        this.security=security; this.failures=failures; this.events=events;
    }
    public LoginResult verify(String challenge, String factor, String code, ClientOrigin origin) {
        var proof=proofs.peek(challenge);
        if (!"LOGIN".equals(proof.purpose())) throw new ApiException(SecurityError.PROOF_INVALID);
        String account=proof.account().toString();
        failures.check("login-mfa",account,origin.clientIp());
        try {
            var result=completion.complete(proof.account(),origin,current -> {
                var currentProof=proofs.require(challenge,current,"LOGIN");
                factors.verify(current.accountId(),factor,code,"LOGIN");
                proofs.consume(challenge,currentProof);
                failures.succeeded("login-mfa",account,origin.clientIp());
                return null;
            });
            return result;
        } catch (ApiException invalid) {
            failed(proof.account(),origin,invalid);
            throw invalid;
        }
    }
    public void sendDirect(String email, ClientOrigin origin) {
        String normalized=PersonalSecurity.normalizeEmail(email);
        var account=queries.emailLoginAccount(normalized);
        if (account.isEmpty()) return;
        // Account existence, mail provider state and resend interval all have the same public response.
        try { security.sendDirectLogin(account.get(),new MailSource(null,origin.clientIp(),origin.traceId())); }
        catch (ApiException unavailable) {
            if (unavailable.errorCode()==CommonErrorCode.SERVICE_UNAVAILABLE) throw unavailable;
        }
    }
    public LoginResult direct(String email, String code, ClientOrigin origin) {
        String normalized=PersonalSecurity.normalizeEmail(email);
        UUID owner=queries.emailLoginAccount(normalized).orElseThrow(() -> new ApiException(SecurityError.VERIFICATION_FAILED));
        failures.check("login-mfa",owner.toString(),origin.clientIp());
        try {
            var result=completion.complete(owner,origin,current -> {
                security.verifyDirectLogin(owner,normalized,code);
                failures.succeeded("login-mfa",owner.toString(),origin.clientIp());
                return null;
            });
            return result;
        } catch (ApiException invalid) {
            failed(owner,origin,invalid);
            throw invalid;
        }
    }
    private void failed(UUID owner, ClientOrigin origin, ApiException invalid) {
        if (invalid.errorCode()==SecurityError.VERIFICATION_FAILED || invalid.errorCode()==SecurityError.CODE_EXHAUSTED
                || invalid.errorCode()==SecurityError.CODE_REPLAYED)
            failures.failed("login-mfa",owner.toString(),origin.clientIp());
        try { events.publishEvent(new LoginAudit(owner,null,null,"LOGIN",false,"VERIFICATION_FAILED",origin,Instant.now())); }
        catch (RuntimeException audit) { throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE); }
    }
}
