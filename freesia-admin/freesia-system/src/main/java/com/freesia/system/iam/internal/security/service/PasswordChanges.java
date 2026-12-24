package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.api.Creator;
import com.freesia.system.iam.internal.password.mapper.PasswordWrites;
import com.freesia.system.iam.internal.password.service.Passwords;
import com.freesia.system.iam.internal.security.dto.SecurityChange;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailSource;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class PasswordChanges {
    private final SecurityActions actions;
    private final SecurityProofs proofs;
    private final Factors factors;
    private final Passwords passwords;
    private final PasswordWrites accounts;
    private final SecurityWrites writes;
    private final Sessions sessions;
    private final SecurityNotices notices;

    public PasswordChanges(SecurityActions actions, SecurityProofs proofs, Factors factors,
                           Passwords passwords, PasswordWrites accounts, SecurityWrites writes,
                           Sessions sessions, SecurityNotices notices) {
        this.actions = actions;
        this.proofs = proofs;
        this.factors = factors;
        this.passwords = passwords;
        this.accounts = accounts;
        this.writes = writes;
        this.sessions = sessions;
        this.notices = notices;
    }

    public SecurityChange changePassword(UUID owner, String access, SecurityInputs.ChangePassword input, MailSource source) {
        validatePassword(input.newPassword(), input.confirmPassword());
        var account = actions.run(owner, access, "iam:security:password-change", source.traceId(), current -> {
            if (input.proofTicket() != null) {
                var proof = proofs.require(input.proofTicket(), current, "PASSWORD_CHANGE");
                proofs.consume(input.proofTicket(), proof);
            } else {
                factors.requirePassword(current, input.currentPassword());
                if (current.state().hasFactor()) factors.verify(current, input.factor(), input.code(), "PASSWORD_CHANGE");
            }
            replacePassword(owner, input.newPassword(), new Creator(owner, current.username()));
            return current;
        });
        return passwordChanged(account, source);
    }

    static void validatePassword(String password, String confirmation) {
        if (password == null || password.isBlank() || !password.equals(confirmation))
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
    }

    SecurityChange passwordChanged(SecurityRecord account, MailSource source) {
        var email = account.state().emailVerifiedAt() == null ? null : account.state().securityEmail();
        return new SecurityChange(true, true, notices.notify(account, email, MailPurpose.PASSWORD_CHANGED_NOTICE, source));
    }

    void replaceRecoveredPassword(SecurityRecord current, String password) {
        if (passwords.verifyAndUpgrade(password, current.passwordHash()) != null)
            throw new ApiException(SecurityError.PASSWORD_UNCHANGED);
        replacePassword(current.accountId(), password, Creator.SYSTEM);
    }

    /** Caller has verified identity under the account lock. Never restore revoked sessions on rollback. */
    private void replacePassword(UUID owner, String password, Creator creator) {
        String hash = passwords.hash(password);
        sessions.revokeAll(owner);
        writes.ensure(owner, creator);
        if (accounts.resetPassword(owner, hash) != 1 || writes.advance(owner) != 1)
            throw new ApiException(SecurityError.STATE_CHANGED);
    }
}
