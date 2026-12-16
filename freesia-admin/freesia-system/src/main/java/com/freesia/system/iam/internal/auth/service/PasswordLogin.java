package com.freesia.system.iam.internal.auth.service;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.common.audit.LoginAudit;
import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.account.dto.AccountCredential;
import com.freesia.system.iam.internal.account.mapper.AccountWrites;
import com.freesia.system.iam.internal.account.query.AccountQueries;
import com.freesia.system.iam.internal.auth.dto.LoginResult;
import com.freesia.system.iam.internal.password.service.Passwords;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.service.PersonalSecurity;
import com.freesia.system.iam.internal.security.service.SecurityActions;
import com.freesia.system.iam.internal.security.service.SecurityProofs;
import com.freesia.system.iam.internal.verification.service.PasswordRequestLimit;
import com.freesia.system.iam.internal.verification.service.VerificationFailures;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;

@Component
public class PasswordLogin {
    private final RuntimeLogMessages logs;
    private final AccountQueries accounts;
    private final AccountWrites writes;
    private final Passwords passwords;
    private final ApplicationEventPublisher events;
    private final PasswordFailures failures;
    private final PasswordRequestLimit requestLimit;
    private final LoginCompletion completion;
    private final SecurityProofs proofs;
    private final SecurityActions actions;
    private final PersonalSecurity security;
    private final VerificationFailures secondFactorFailures;
    public PasswordLogin(AccountQueries accounts, AccountWrites writes, Passwords passwords,
                         ApplicationEventPublisher events, PasswordFailures failures, PasswordRequestLimit requestLimit,
                         LoginCompletion completion, SecurityProofs proofs, SecurityActions actions,
                         PersonalSecurity security, VerificationFailures secondFactorFailures, RuntimeLogMessages logs) {
        this.logs = logs;
        this.accounts=accounts; this.writes=writes; this.passwords=passwords; this.events=events;
        this.failures=failures; this.requestLimit=requestLimit; this.completion=completion;
        this.proofs=proofs; this.actions=actions; this.security=security; this.secondFactorFailures=secondFactorFailures;
    }

    private record Verified(AccountCredential account, String upgraded, String emailInput) {
        @Override public String toString() { return "Verified[redacted]"; }
    }

    private Verified verify(String input, String password, ClientOrigin origin) {
        String ip = origin.clientIp();
        try {
            requestLimit.request(ip);
        } catch (ApiException paused) {
            failure(null, null, origin, "PASSWORD_PAUSED");
            throw paused;
        }
        String identifier = input.trim();
        String email = identifier.contains("@") ? identifier.toLowerCase(Locale.ROOT) : null;
        var account = accounts.credential(identifier, email);
        UUID id = account.map(AccountCredential::id).orElse(null);
        String username = account.map(AccountCredential::username).orElse(null);
        // Keep the existing username + IP failure budget for both ways of identifying the account.
        String subject = username != null ? username : identifier;
        try {
            failures.check(subject, ip);
        } catch (ApiException paused) {
            failure(id, username, origin, "PASSWORD_PAUSED");
            throw paused;
        }
        String upgraded = passwords.verifyAndUpgrade(password, account.map(AccountCredential::passwordHash).orElse(null));
        boolean valid = upgraded != null && account.isPresent() && account.get().enabled() && !account.get().deleted();
        try {
            if (valid) failures.succeeded(subject, ip);
            else failures.failed(subject, ip);
        } catch (ApiException paused) {
            failure(id, username, origin, "PASSWORD_PAUSED");
            throw paused;
        }
        if (!valid) {
            failure(id, username, origin, "INVALID_CREDENTIALS");
            throw new ApiException(IamErrorCode.INVALID_CREDENTIALS);
        }
        return new Verified(account.orElseThrow(), upgraded, identifier.equals(username) ? null : identifier);
    }

    private void recheck(Verified verified, String password, SecurityRecord current) {
        // The name or security mailbox may have changed while password verification ran outside the lock.
        String emailInput = verified.emailInput();
        boolean stillBound = emailInput == null
                ? current.username().equals(verified.account().username())
                : current.state().emailVerifiedAt() != null
                    && emailInput.toLowerCase(Locale.ROOT).equals(current.state().securityEmail())
                    && !accounts.usernameExists(emailInput);
        if (!stillBound) throw new ApiException(IamErrorCode.INVALID_CREDENTIALS);
        String replacement=current.passwordHash().equals(verified.account().passwordHash())
                ? verified.upgraded() : passwords.verifyAndUpgrade(password,current.passwordHash());
        if (replacement==null) throw new ApiException(IamErrorCode.INVALID_CREDENTIALS);
        if (!replacement.equals(current.passwordHash())) writes.upgradePassword(current.accountId(),current.passwordHash(),replacement);
    }
    public LoginResult login(String identifier, String password, ClientOrigin origin) {
        var verified = verify(identifier, password, origin);
        try {
            return completion.complete(verified.account().id(),origin,"password","password",current -> {
                recheck(verified,password,current);
                if (!current.state().hasFactor()) return null;
                String challenge=proofs.issue(current,"LOGIN",null,null);
                var methods=new ArrayList<String>();
                if (current.state().totpEnabled()) methods.add("totp");
                if (current.state().emailMfa()) methods.add("email");
                if (current.state().totpEnabled() && current.state().recoveryRemaining()>0) methods.add("recovery");
                events.publishEvent(new OperationAudit(current.accountId(),"iam:auth:challenge","account",
                        current.accountId().toString(),true,"OK",origin.traceId(),Instant.now()));
                return new LoginResult.Challenge(challenge,methods,methods.getFirst(),mask(current.state().securityEmail()),6,SecurityProofs.TTL);
            });
        } catch (ApiException failed) {
            if (failed.errorCode()==IamErrorCode.INVALID_CREDENTIALS || failed.errorCode()==IamErrorCode.SESSION_INVALID)
                failure(verified.account().id(), verified.account().username(), origin, "INVALID_CREDENTIALS");
            throw failed;
        }
    }
    public PersonalSecurity.ProvisionResult lost(String identifier, String password, String recoveryCode, ClientOrigin origin) {
        var verified = verify(identifier, password, origin);
        String account=verified.account().id().toString();
        secondFactorFailures.check("login-mfa",account,origin.clientIp());
        try {
            return actions.run(verified.account().id(),null,"iam:auth:totp-lost",origin.traceId(),current -> {
                recheck(verified,password,current);
                return security.beginLost(current.accountId(),recoveryCode);
            });
        } catch (ApiException invalid) {
            if (invalid.errorCode()==SecurityError.VERIFICATION_FAILED || invalid.errorCode()==SecurityError.CODE_EXHAUSTED)
                secondFactorFailures.failed("login-mfa",account,origin.clientIp());
            throw invalid;
        }
    }
    private static String mask(String email) {
        if (email==null) return null;
        int at=email.indexOf('@');
        return email.substring(0,1)+"***"+email.substring(at);
    }
    private void failure(UUID account, String username, ClientOrigin origin, String outcome) {
        try { events.publishEvent(new LoginAudit(account, username, null, "LOGIN",
                "password", "password", false, outcome, origin, Instant.now())); }
        catch (RuntimeException auditFailure) {
            org.slf4j.LoggerFactory.getLogger(PasswordLogin.class).error(
                    logs.resolve("iam.message.log.login-audit-failed"));
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
