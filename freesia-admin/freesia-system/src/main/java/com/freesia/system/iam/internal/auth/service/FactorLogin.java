package com.freesia.system.iam.internal.auth.service;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.common.audit.LoginAudit;
import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.security.service.SecurityEmails;
import com.freesia.system.iam.internal.verification.dto.AccessPolicyError;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.internal.auth.dto.LoginResult;
import com.freesia.system.iam.internal.availability.service.ValkeyAvailability;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.security.service.Factors;
import com.freesia.system.iam.internal.security.service.LoginCodes;
import com.freesia.system.iam.internal.security.service.SecurityProofs;
import com.freesia.system.iam.internal.verification.service.VerificationFailures;
import com.freesia.system.notification.api.MailSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import java.time.Instant;
import java.util.UUID;

/** Old password-challenge/email-code flows adapted to the current single session issuer. */
@Component
public class FactorLogin {
    private final VerificationPolicies policies;
    private final RuntimeLogMessages logs;
    private final LoginCompletion completion;
    private final SecurityProofs proofs;
    private final SecurityQueries queries;
    private final Factors factors;
    private final LoginCodes loginCodes;
    private final VerificationFailures failures;
    private final ApplicationEventPublisher events;
    private final ValkeyAvailability availability;
    public FactorLogin(LoginCompletion completion, SecurityProofs proofs, SecurityQueries queries, Factors factors,
                       LoginCodes loginCodes, VerificationFailures failures, ApplicationEventPublisher events,
                       ValkeyAvailability availability, RuntimeLogMessages logs, VerificationPolicies policies) {
        this.policies = policies;
        this.logs = logs;
        this.completion=completion; this.proofs=proofs; this.queries=queries; this.factors=factors;
        this.loginCodes=loginCodes; this.failures=failures; this.events=events;
        this.availability=availability;
    }
    public LoginResult verify(String challenge, String factor, String code, ClientOrigin origin) {
        String method=factorMethod(factor);
        UUID owner=null;
        try {
            var proof=proofs.peek(challenge);
            owner=proof.account();
            if (!"LOGIN".equals(proof.purpose())) throw new ApiException(SecurityError.PROOF_INVALID);
            String account=owner.toString();
            failures.check("login-mfa",account,origin.clientIp());
            var result=completion.complete(owner,origin,method,"mfa",current -> {
                var currentProof=proofs.require(challenge,current,"LOGIN");
                factors.verify(current.accountId(),factor,code,"LOGIN");
                proofs.consume(challenge,currentProof);
                failures.succeeded("login-mfa",account,origin.clientIp());
                return null;
            });
            return result;
        } catch (ApiException invalid) {
            failed(owner,method,"mfa",origin,invalid);
            throw invalid;
        }
    }
    public void sendDirect(String email, ClientOrigin origin) {
        if (!policies.access().emailLoginEnabled()) throw new ApiException(AccessPolicyError.LOGIN_DISABLED);
        String normalized=SecurityEmails.normalizeEmail(email);
        // Probe the shared dependency before looking up identity, including unknown/ineligible mailboxes.
        availability.requireAvailable();
        try {
            var account=queries.emailLoginAccount(normalized);
            if (account.isEmpty()) return;
            loginCodes.sendDirectLogin(account.get(),new MailSource(null,origin.clientIp(),origin.traceId()));
        } catch (ApiException unavailable) {
            // Provider outcomes and resend intervals remain neutral; infrastructure outages are 503.
            if (unavailable.errorCode()==CommonErrorCode.SERVICE_UNAVAILABLE || unavailable.errorCode()==AccessPolicyError.LOGIN_DISABLED) throw unavailable;
        } catch (DataAccessException | TransactionException unavailable) {
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
    public LoginResult direct(String email, String code, ClientOrigin origin) {
        String normalized=SecurityEmails.normalizeEmail(email);
        UUID owner=null;
        try {
            if (!policies.access().emailLoginEnabled()) throw new ApiException(AccessPolicyError.LOGIN_DISABLED);
            owner=queries.emailLoginAccount(normalized).orElseThrow(() -> new ApiException(SecurityError.VERIFICATION_FAILED));
            failures.check("login-mfa",owner.toString(),origin.clientIp());
            var result=completion.complete(owner,origin,"email_code","email_code",current -> {
                loginCodes.verifyDirectLogin(current, normalized, code);
                failures.succeeded("login-mfa",current.accountId().toString(),origin.clientIp());
                return null;
            });
            return result;
        } catch (ApiException invalid) {
            failed(owner,"email_code","email_code",origin,invalid);
            throw invalid;
        }
    }
    private static String factorMethod(String factor) {
        return switch (factor == null ? "" : factor) {
            case "totp" -> "password_totp";
            case "email" -> "password_email";
            // The existing login_method column is varchar(16); keep the recovery method distinct.
            case "recovery" -> "password_recover";
            default -> "password_mfa";
        };
    }
    private void failed(UUID owner, String method, String stage, ClientOrigin origin, ApiException invalid) {
        try {
            if (owner!=null && (invalid.errorCode()==SecurityError.VERIFICATION_FAILED
                    || invalid.errorCode()==SecurityError.CODE_EXHAUSTED || invalid.errorCode()==SecurityError.CODE_REPLAYED))
                failures.failed("login-mfa",owner.toString(),origin.clientIp());
        } finally {
            String outcome=invalid.errorCode() instanceof Enum<?> error ? error.name() : "VERIFICATION_FAILED";
            try { events.publishEvent(new LoginAudit(owner,null,null,"LOGIN",method,stage,false,outcome,origin,Instant.now())); }
            catch (RuntimeException audit) {
                org.slf4j.LoggerFactory.getLogger(FactorLogin.class).error(
                        logs.resolve("iam.message.log.factor-audit-failed"));
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            }
        }
    }
}
