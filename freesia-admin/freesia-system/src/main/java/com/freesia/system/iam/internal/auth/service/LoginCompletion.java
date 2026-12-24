package com.freesia.system.iam.internal.auth.service;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.common.audit.LoginAudit;
import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.identity.query.IdentityQueries;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.auth.dto.LoginResult;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.session.dto.SessionCredentials;
import com.freesia.system.iam.internal.session.query.SessionPolicyQueries;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/** The existing prepare → audit → authoritative recheck → activate session path, shared by every login method. */
@Component
public class LoginCompletion {
    private final VerificationPolicies policies;
    private final RuntimeLogMessages logs;
    private final IdentityQueries accounts;
    private final SecurityQueries security;
    private final Sessions sessions;
    private final SessionPolicyQueries policy;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;
    public LoginCompletion(IdentityQueries accounts, SecurityQueries security, Sessions sessions,
                           SessionPolicyQueries policy, ApplicationEventPublisher events, PlatformTransactionManager transactions,
                           RuntimeLogMessages logs, VerificationPolicies policies) {
        this.policies = policies;
        this.logs = logs;
        this.accounts=accounts; this.security=security; this.sessions=sessions; this.policy=policy; this.events=events;
        transaction=new TransactionTemplate(transactions);
    }
    private record Prepared(SecurityRecord current, LoginResult result, long generation) {}
    public LoginResult complete(UUID owner, ClientOrigin origin, String method, String stage,
                                Function<SecurityRecord, LoginResult.Challenge> verify) {
        var created=new AtomicReference<SessionCredentials>();
        try {
            Prepared prepared=transaction.execute(status -> {
                var locked=accounts.lock(owner);
                if (!locked.enabled() || locked.deleted()) throw new ApiException(IamErrorCode.INVALID_CREDENTIALS);
                long generation = policies.lockLogin(owner, "email_code".equals(method));
                var current=security.record(owner);
                var challenge=verify.apply(current);
                if (challenge!=null) return new Prepared(current,new LoginResult(null,challenge), generation);
                var issued=sessions.create(owner,current.username(),policy.policy(),current.sessionVersion());
                created.set(issued);
                return new Prepared(current,new LoginResult(issued,null), generation);
            });
            if (prepared.result().challenge()!=null) return prepared.result();
            var credentials=prepared.result().credentials();
            events.publishEvent(new LoginAudit(owner,prepared.current().username(),credentials.sessionId(),"LOGIN",
                    method,stage,true,"SUCCESS",origin,Instant.now()));
            return transaction.execute(status -> {
                var locked=accounts.lock(owner);
                if (!locked.enabled() || locked.deleted() || locked.version()!=prepared.current().sessionVersion()
                        || security.state(owner).securityVersion()!=prepared.current().state().securityVersion())
                    throw new ApiException(IamErrorCode.INVALID_CREDENTIALS);
                if (policies.lockLogin(owner, "email_code".equals(method)) != prepared.generation())
                    throw new ApiException(IamErrorCode.INVALID_CREDENTIALS);
                sessions.activate(credentials.sessionId());
                return prepared.result();
            });
        } catch (RuntimeException failed) {
            var credentials=created.get();
            if (credentials!=null) {
                try { sessions.revoke(credentials.sessionId(),credentials.token()); }
                catch (RuntimeException cleanup) {
                    org.slf4j.LoggerFactory.getLogger(LoginCompletion.class).error(
                            logs.resolve("iam.message.log.pending-login-cleanup"));
                }
            }
            if (failed instanceof ApiException api) throw api;
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
