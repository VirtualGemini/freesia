package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.internal.account.mapper.AccountWrites;
import com.freesia.system.iam.internal.password.service.Passwords;
import com.freesia.system.iam.internal.security.dto.*;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.notification.api.*;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Adapted personal-security flows; SMTP is deliberately outside SecurityActions' short transactions. */
@Component
public class PersonalSecurity {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecurityActions actions;
    private final SecurityQueries queries;
    private final SecurityWrites writes;
    private final AccountWrites accounts;
    private final Passwords passwords;
    private final Sessions sessions;
    private final Factors factors;
    private final Totp totp;
    private final TotpSecrets secrets;
    private final SecurityProofs proofs;
    private final EmailCodes codes;

    public PersonalSecurity(SecurityActions actions, SecurityQueries queries, SecurityWrites writes,
                            AccountWrites accounts, Passwords passwords, Sessions sessions, Factors factors,
                            Totp totp, TotpSecrets secrets, SecurityProofs proofs, EmailCodes codes) {
        this.actions = actions; this.queries = queries; this.writes = writes; this.accounts = accounts;
        this.passwords = passwords; this.sessions = sessions; this.factors = factors; this.totp = totp;
        this.secrets = secrets; this.proofs = proofs; this.codes = codes;
    }
    public record ProofResult(String proofTicket, int expiresInSeconds) {
        @Override public String toString() { return "ProofResult[redacted]"; }
    }
    public record ProvisionResult(String proofTicket, int expiresInSeconds, String secret, String otpAuthUri,
                                  String issuer, String accountName, int digits, int periodSeconds, String algorithm) {
        @Override public String toString() { return "ProvisionResult[redacted]"; }
    }
    public record RecoveryResult(List<String> recoveryCodes, boolean requiresLogin) {
        @Override public String toString() { return "RecoveryResult[redacted]"; }
    }
    private record Notice(SecurityRecord account, String email, boolean requiresLogin) {}

    public ProvisionResult provision(UUID owner, String access, SecurityInputs.Provision input, String trace) {
        return actions.run(owner, access, "iam:security:totp-provision", trace, current -> {
            String purpose;
            if ("rebind".equals(input.mode())) {
                if (!current.state().totpEnabled()) throw unavailable();
                factors.verify(owner, "totp", input.code(), "TOTP_REBIND");
                purpose = "TOTP_REBIND";
            } else if ("enable".equals(input.mode()) || input.mode() == null) {
                if (current.state().totpEnabled()) throw changed();
                password(current, input.currentPassword());
                if (current.state().hasFactor()) factors.verify(owner, input.factor(), input.code(), "TOTP_ENABLE");
                purpose = "TOTP_ENABLE";
            } else throw new ApiException(CommonErrorCode.BAD_REQUEST);
            return provision(current, purpose);
        });
    }
    private ProvisionResult provision(SecurityRecord current, String purpose) {
        String secret = totp.secret();
        var sealed = secrets.encrypt(current.accountId(), secret);
        String ticket = proofs.issue(current, purpose, sealed.cipher(), sealed.version());
        return new ProvisionResult(ticket, SecurityProofs.TTL, secret, totp.uri(secret, current.username()),
                "Freesia", current.username(), 6, 30, "SHA1");
    }
    public RecoveryResult confirmTotp(UUID owner, String access, SecurityInputs.Confirm input, String trace) {
        return actions.run(owner, access, "iam:security:totp-bind", trace, current -> {
            var proof = proofs.peek(input.proofTicket());
            if (!List.of("TOTP_ENABLE", "TOTP_REBIND", "LOST").contains(proof.purpose())) throw invalid();
            proof = proofs.require(input.proofTicket(), current, proof.purpose());
            if ("TOTP_ENABLE".equals(proof.purpose()) == current.state().totpEnabled()) throw changed();
            String secret = secrets.decrypt(owner, proof.keyVersion(), proof.cipher());
            long step = totp.verify(secret, input.code());
            // A pending proof may predate an operator rotation. Persist only under the current key,
            // and leave the proof unconsumed if that deployment key is unavailable.
            var sealed = secrets.encrypt(owner, secret);
            proofs.consume(input.proofTicket(), proof);
            writes.ensure(owner);
            writes.bindTotp(owner, sealed.cipher(), sealed.version());
            UUID binding = queries.state(owner).bindingId();
            if (writes.consumeStep(binding, step) != 1) throw new ApiException(SecurityError.CODE_REPLAYED);
            List<String> recovery = replaceRecovery(owner, binding);
            revoke(owner);
            return new RecoveryResult(recovery, true);
        });
    }
    public SecurityChange disableTotp(UUID owner, String access, SecurityInputs.Proof input, String trace) {
        return actions.run(owner, access, "iam:security:totp-disable", trace, current -> {
            password(current, input.currentPassword());
            factors.verify(owner, "totp", input.code(), "TOTP_DISABLE");
            writes.clearRecovery(owner); writes.clearTotp(owner); revoke(owner);
            return new SecurityChange(true, true, "NOT_REQUIRED");
        });
    }
    public RecoveryResult regenerate(UUID owner, String access, SecurityInputs.Proof input, String trace) {
        return actions.run(owner, access, "iam:security:recovery-regenerate", trace, current -> {
            password(current, input.currentPassword());
            factors.verify(owner, "totp", input.code(), "RECOVERY_REGENERATE");
            List<String> recovery = replaceRecovery(owner, current.state().bindingId());
            writes.advance(owner);
            return new RecoveryResult(recovery, false);
        });
    }
    /** The auth caller already verified the password, then invokes this under the same account lock. */
    public ProvisionResult beginLost(UUID owner, String recoveryCode) {
        factors.verify(owner, "recovery", recoveryCode, "LOST");
        return provision(queries.record(owner), "LOST");
    }
    public RecoveryResult finishLost(SecurityInputs.Confirm input, String trace) {
        var proof = proofs.peek(input.proofTicket());
        if (!"LOST".equals(proof.purpose())) throw invalid();
        return confirmTotp(proof.account(), null, input, trace);
    }
    public void cancel(UUID owner, String access, String proof, String trace) {
        actions.run(owner, access, "iam:security:proof-cancel", trace, current -> {
            proofs.cancel(owner, proof); return true;
        });
    }

    public ProofResult verifyIdentity(UUID owner, String access, SecurityInputs.Proof input, String trace) {
        return actions.run(owner, access, "iam:security:identity-proof", trace, current -> {
            String purpose = input.purpose() == null ? "EMAIL_BIND" : input.purpose();
            if (!List.of("EMAIL_BIND", "PASSWORD_CHANGE").contains(purpose)) throw invalid();
            if ("PASSWORD_CHANGE".equals(purpose) || !current.state().hasFactor()) password(current, input.currentPassword());
            if (current.state().hasFactor()) factors.verify(owner, input.factor(), input.code(), purpose);
            return new ProofResult(proofs.issue(current, purpose, null, null), SecurityProofs.TTL);
        });
    }
    public MailResult sendBindCode(UUID owner, String access, SecurityInputs.EmailCode input, MailSource source) {
        var pending = actions.run(owner, access, "iam:security:email-send", source.traceId(), current -> {
            proofs.require(input.proofTicket(), current, "EMAIL_BIND");
            String email = bindingEmail(input.newEmail());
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
            String email = bindingEmail(input.newEmail());
            if (email.equals(current.state().securityEmail()) || !queries.emailAvailable(owner, email))
                throw new ApiException(SecurityError.EMAIL_USED);
            codes.verify(current, email, "EMAIL_BIND", input.newEmailCode());
            proofs.consume(input.proofTicket(), proof);
            writes.ensure(owner); writes.bindEmail(owner, email);
            boolean revoked = current.state().emailMfa();
            if (revoked) revoke(owner);
            return new Notice(current, current.state().emailVerifiedAt() == null ? null : current.state().securityEmail(), revoked);
        });
        return new SecurityChange(true, notice.requiresLogin(), codes.notify(notice.account(), notice.email(), MailPurpose.EMAIL_CHANGED_NOTICE, source));
    }
    private static void requirePendingEmail(SecurityState state, long version) {
        if (version != state.securityVersion()) throw changed();
        if (state.securityEmail() == null || state.emailVerifiedAt() != null) throw unavailable();
    }
    public MailResult sendQualificationCode(UUID owner, String access, long version, MailSource source) {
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
    public MailResult sendFactorCode(UUID owner, String access, String purpose, MailSource source) {
        if (purpose == null || !List.of("TOTP_ENABLE", "EMAIL_DISABLE", "EMAIL_BIND", "PASSWORD_CHANGE").contains(purpose))
            throw invalid();
        var pending = actions.run(owner, access, "iam:security:factor-send", source.traceId(), current -> {
            if (!current.state().emailMfa() || current.state().emailVerifiedAt() == null) throw unavailable();
            return codes.prepare(current, current.state().securityEmail(), purpose, MailPurpose.SENSITIVE_OPERATION_CODE);
        });
        return codes.deliver(pending, source);
    }
    /** Auth challenges are checked again under the same lock that captures the code's generation. */
    public MailResult sendLoginFactorCode(String challenge, MailSource source) {
        var candidate = proofs.peek(challenge);
        if (!"LOGIN".equals(candidate.purpose())) throw invalid();
        var pending = actions.run(candidate.account(), null, "iam:security:login-factor-send", source.traceId(), current -> {
            proofs.require(challenge, current, "LOGIN");
            if (!current.state().emailMfa() || current.state().emailVerifiedAt() == null) throw unavailable();
            return codes.prepare(current, current.state().securityEmail(), "LOGIN", MailPurpose.LOGIN_MFA_CODE);
        });
        return codes.deliver(pending, source);
    }
    public SecurityChange emailFactor(UUID owner, String access, SecurityInputs.EmailFactor input, String trace) {
        return actions.run(owner, access, "iam:security:email-factor", trace, current -> {
            password(current, input.currentPassword());
            if (input.enabled() == current.state().emailMfa()) throw changed();
            if (input.enabled()) {
                if (current.state().emailVerifiedAt() == null) throw unavailable();
                if (current.state().totpEnabled()) factors.verify(owner, "totp", input.code(), "EMAIL_ENABLE");
            } else factors.verify(owner, input.factor(), input.code(), "EMAIL_DISABLE");
            writes.emailFactor(owner, input.enabled()); revoke(owner);
            return new SecurityChange(true, true, "NOT_REQUIRED");
        });
    }
    public SecurityChange changePassword(UUID owner, String access, SecurityInputs.ChangePassword input, MailSource source) {
        validatePassword(input.newPassword(), input.confirmPassword());
        var account = actions.run(owner, access, "iam:security:password-change", source.traceId(), current -> {
            if (input.proofTicket() != null) {
                var proof = proofs.require(input.proofTicket(), current, "PASSWORD_CHANGE");
                proofs.consume(input.proofTicket(), proof);
            } else {
                password(current, input.currentPassword());
                if (current.state().hasFactor()) factors.verify(owner, input.factor(), input.code(), "PASSWORD_CHANGE");
            }
            replacePassword(owner, input.newPassword());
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
        return new SecurityChange(true, true, codes.notify(account, email, MailPurpose.PASSWORD_CHANGED_NOTICE, source));
    }

    void replaceRecoveredPassword(SecurityRecord current, String password) {
        if (passwords.verifyAndUpgrade(password, current.passwordHash()) != null)
            throw new ApiException(SecurityError.PASSWORD_UNCHANGED);
        replacePassword(current.accountId(), password);
    }

    /** Caller has verified identity under the account lock. Never restore revoked sessions on rollback. */
    private void replacePassword(UUID owner, String password) {
        String hash = passwords.hash(password);
        sessions.revokeAll(owner);
        writes.ensure(owner);
        if (accounts.resetPassword(owner, hash) != 1 || writes.advance(owner) != 1)
            throw new ApiException(SecurityError.STATE_CHANGED);
    }

    /** Called by auth after its neutral eligibility check. Does not establish a session. */
    public MailResult sendDirectLogin(UUID owner, MailSource source) {
        var pending = actions.run(owner, null, "iam:security:email-login-send", source.traceId(), current -> {
            if (!current.state().emailLoginEligible()) throw unavailable();
            return codes.prepare(current, current.state().securityEmail(), "DIRECT_LOGIN", MailPurpose.LOGIN_CODE);
        });
        return codes.deliver(pending, source);
    }
    public long verifyDirectLogin(UUID owner, String email, String code) {
        var current = queries.record(owner);
        if (!current.state().emailLoginEligible() || !normalizeEmail(email).equals(current.state().securityEmail())) throw invalid();
        codes.verify(current, current.state().securityEmail(), "DIRECT_LOGIN", code);
        return current.state().securityVersion();
    }
    private void password(SecurityRecord current, String supplied) {
        if (supplied == null || supplied.isBlank() || passwords.verifyAndUpgrade(supplied, current.passwordHash()) == null)
            throw new ApiException(SecurityError.VERIFICATION_FAILED);
    }
    private List<String> replaceRecovery(UUID owner, UUID binding) {
        var unique = new LinkedHashSet<String>();
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        while (unique.size() < 12) {
            StringBuilder code = new StringBuilder(9);
            for (int i = 0; i < 8; i++) {
                if (i == 4) code.append('-');
                code.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
            }
            unique.add(code.toString());
        }
        writes.clearRecovery(owner);
        for (String code : unique) writes.addRecovery(owner, binding, Sessions.digest(code));
        return List.copyOf(unique);
    }
    private void revoke(UUID owner) { sessions.revokeAll(owner); writes.revokeGeneration(owner); }
    /** Reject undeliverable mailbox syntax before saving a new address, without changing existing sign-in aliases. */
    static String bindingEmail(String value) {
        String email = normalizeEmail(value);
        int at = email.indexOf('@');
        if (at > 64 || email.startsWith(".") || email.contains("..") || email.charAt(at - 1) == '.')
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        for (String label : email.substring(at + 1).split("\\.")) {
            if (label.isEmpty() || label.length() > 63 || label.startsWith("-") || label.endsWith("-"))
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
        }
        return email;
    }
    public static String normalizeEmail(String value) {
        if (value == null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        String email = value.trim().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !email.matches("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}"))
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        return email;
    }
    private static ApiException invalid() { return new ApiException(SecurityError.PROOF_INVALID); }
    private static ApiException changed() { return new ApiException(SecurityError.STATE_CHANGED); }
    private static ApiException unavailable() { return new ApiException(SecurityError.FACTOR_UNAVAILABLE); }
}
