package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.audit.api.Creator;
import com.freesia.system.iam.internal.security.dto.EmailCodeResult;
import com.freesia.system.iam.internal.security.dto.SecurityChange;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.dto.SecurityState;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailSource;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class EmailSettings {
    private final SecurityActions actions;
    private final SecurityQueries queries;
    private final SecurityWrites writes;
    private final SecurityProofs proofs;
    private final Factors factors;
    private final EmailCodes codes;
    private final SecurityNotices notices;
    private final SecuritySessions revocations;

    public EmailSettings(SecurityActions actions, SecurityQueries queries, SecurityWrites writes,
                         SecurityProofs proofs, Factors factors, EmailCodes codes, SecurityNotices notices,
                         SecuritySessions revocations) {
        this.actions = actions;
        this.queries = queries;
        this.writes = writes;
        this.proofs = proofs;
        this.factors = factors;
        this.codes = codes;
        this.notices = notices;
        this.revocations = revocations;
    }

    private record Notice(SecurityRecord account, String email, boolean requiresLogin) {}

    public EmailCodeResult sendBindCode(UUID owner, String access, SecurityInputs.EmailCode input, MailSource source) {
        var pending = actions.run(owner, access, "iam:security:email-send", source.traceId(), current -> {
            proofs.require(input.proofTicket(), current, "EMAIL_BIND");
            String email = SecurityEmails.bindingEmail(input.newEmail());
            if (email.equals(current.state().securityEmail()) || !queries.emailAvailable(owner, email))
                throw new ApiException(SecurityError.EMAIL_USED);
            return codes.prepare(current, email, "EMAIL_BIND",
                    current.state().emailVerifiedAt() == null ? MailPurpose.BIND_EMAIL_CODE : MailPurpose.REBIND_EMAIL_CODE);
        });
        return codes.deliver(pending, source);
    }

    public SecurityChange bindEmail(UUID owner, String access, SecurityInputs.BindEmail input, MailSource source) {
        var notice = actions.run(owner, access, "iam:security:email-bind", source.traceId(), current -> {
            var proof = proofs.require(input.proofTicket(), current, "EMAIL_BIND");
            String email = SecurityEmails.bindingEmail(input.newEmail());
            if (email.equals(current.state().securityEmail()) || !queries.emailAvailable(owner, email))
                throw new ApiException(SecurityError.EMAIL_USED);
            codes.verify(current, email, "EMAIL_BIND", input.newEmailCode());
            proofs.consume(input.proofTicket(), proof);
            writes.ensure(owner, new Creator(owner, current.username()));
            writes.bindEmail(owner, email);
            boolean revoked = current.state().emailMfa();
            if (revoked) revocations.revokeGeneration(owner);
            return new Notice(current, current.state().emailVerifiedAt() == null ? null : current.state().securityEmail(), revoked);
        });
        return new SecurityChange(true, notice.requiresLogin(), notices.notify(notice.account(), notice.email(), MailPurpose.EMAIL_CHANGED_NOTICE, source));
    }

    private static void requirePendingEmail(SecurityState state, long version) {
        if (version != state.securityVersion()) throw new ApiException(SecurityError.STATE_CHANGED);
        if (state.securityEmail() == null || state.emailVerifiedAt() != null) throw new ApiException(SecurityError.FACTOR_UNAVAILABLE);
    }

    public EmailCodeResult sendQualificationCode(UUID owner, String access, long version, MailSource source) {
        var pending = actions.run(owner, access, "iam:security:email-qualify-send", source.traceId(), current -> {
            requirePendingEmail(current.state(), version);
            return codes.prepare(current, current.state().securityEmail(), "EMAIL_QUALIFY", MailPurpose.EMAIL_LOGIN_ENABLE_CODE);
        });
        return codes.deliver(pending, source);
    }

    public SecurityChange qualifyEmail(UUID owner, String access, String code, long version, String trace) {
        return actions.run(owner, access, "iam:security:email-qualify", trace, current -> {
            requirePendingEmail(current.state(), version);
            codes.verify(current, current.state().securityEmail(), "EMAIL_QUALIFY", code);
            writes.qualifyEmail(owner);
            return new SecurityChange(true, false, "NOT_REQUIRED");
        });
    }

    public SecurityChange emailFactor(UUID owner, String access, SecurityInputs.EmailFactor input, String trace) {
        return actions.run(owner, access, "iam:security:email-factor", trace, current -> {
            factors.requirePassword(current, input.currentPassword());
            if (input.enabled() == current.state().emailMfa()) throw new ApiException(SecurityError.STATE_CHANGED);
            if (input.enabled()) {
                if (current.state().emailVerifiedAt() == null) throw new ApiException(SecurityError.FACTOR_UNAVAILABLE);
                if (current.state().totpEnabled()) factors.verify(current, "totp", input.code(), "EMAIL_ENABLE");
            } else factors.verify(current, input.factor(), input.code(), "EMAIL_DISABLE");
            writes.emailFactor(owner, input.enabled());
            revocations.revokeGeneration(owner);
            return new SecurityChange(true, true, "NOT_REQUIRED");
        });
    }
}
