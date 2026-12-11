package com.freesia.system.iam.internal.security.controller;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.common.error.ApiException;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.origin.service.ClientOrigins;
import com.freesia.system.iam.internal.security.dto.*;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.security.service.PersonalSecurity;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.iam.internal.verification.service.VerificationFailures;
import com.freesia.system.notification.api.MailResult;
import com.freesia.system.notification.api.MailSource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/account/security")
class PersonalSecurityController {
    private final Sessions sessions;
    private final SecurityQueries queries;
    private final PersonalSecurity security;
    private final ClientOrigins origins;
    private final VerificationFailures failures;
    PersonalSecurityController(Sessions sessions, SecurityQueries queries, PersonalSecurity security,
                               ClientOrigins origins, VerificationFailures failures) {
        this.sessions = sessions; this.queries = queries; this.security = security;
        this.origins = origins; this.failures = failures;
    }
    @ModelAttribute void protectResponse(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }
    record Mfa(boolean email, boolean totp) {}
    record Status(String email, String emailMasked, Instant emailVerifiedAt, Instant lastPasswordChangeAt,
                  Mfa mfa, boolean emailLoginEligible, int recoveryRemaining, long securityVersion,
                  List<String> loginMethods, List<String> effectiveLoginMethods, List<String> allowedLoginMethods,
                  List<String> adminDisabledLoginMethods, boolean passwordRequired) {}

    @RequireAuthenticated
    @GetMapping("/status")
    R<Status> status(@RequestHeader("Authorization") String token) {
        var state = queries.state(sessions.authenticate(token));
        List<String> methods = state.emailLoginEligible() ? List.of("password", "email_code") : List.of("password");
        return R.ok(new Status(state.securityEmail(), mask(state.securityEmail()), state.emailVerifiedAt(), state.lastPasswordChangeAt(),
                new Mfa(state.emailMfa(), state.totpEnabled()), state.emailLoginEligible(), state.recoveryRemaining(),
                state.securityVersion(), methods, methods, List.of("password", "email_code"), List.of(), true));
    }

    @RequireAuthenticated
    @PostMapping("/mfa/totp/provision")
    R<PersonalSecurity.ProvisionResult> provision(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.Provision input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.provision(owner, token, input, source.traceId())));
    }
    @RequireAuthenticated
    @PutMapping({"/mfa/totp/enable", "/mfa/totp/rebind"})
    R<PersonalSecurity.RecoveryResult> enable(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.Confirm input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.confirmTotp(owner, token, input, source.traceId())));
    }
    @RequireAuthenticated
    @PutMapping("/mfa/totp/disable")
    R<PersonalSecurity.Changed> disable(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.Proof input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.disableTotp(owner, token, input, source.traceId())));
    }
    @RequireAuthenticated
    @PostMapping("/mfa/totp/recovery-codes")
    R<PersonalSecurity.RecoveryResult> regenerate(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.Proof input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.regenerate(owner, token, input, source.traceId())));
    }
    @RequireAuthenticated
    @PostMapping("/proof/cancel")
    R<Boolean> cancel(@RequestHeader("Authorization") String token, @RequestBody SecurityInputs.Confirm input,
                      HttpServletRequest request) {
        UUID owner = sessions.authenticate(token);
        security.cancel(owner, token, input.proofTicket(), origins.from(request).traceId());
        return R.ok(true);
    }
    @RequireAuthenticated
    @PostMapping("/email/rebind/proof/verify")
    R<PersonalSecurity.ProofResult> proof(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.Proof input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        var scoped = new SecurityInputs.Proof(input.currentPassword(), input.factor(), input.code(), "EMAIL_BIND");
        return R.ok(verify(owner, source, () -> security.verifyIdentity(owner, token, scoped, source.traceId())));
    }
    @RequireAuthenticated
    @PostMapping("/password/proof")
    R<PersonalSecurity.ProofResult> passwordProof(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.Proof input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        var scoped = new SecurityInputs.Proof(input.currentPassword(), input.factor(), input.code(), "PASSWORD_CHANGE");
        return R.ok(verify(owner, source, () -> security.verifyIdentity(owner, token, scoped, source.traceId())));
    }
    @RequireAuthenticated
    @PostMapping("/email/rebind/send-code")
    R<MailResult> sendEmail(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.EmailCode input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token);
        return R.ok(security.sendBindCode(owner, token, input, mailSource(owner, request)));
    }
    @RequireAuthenticated
    @PutMapping("/email/rebind")
    R<PersonalSecurity.Changed> bindEmail(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.BindEmail input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.bindEmail(owner, token, input, mailSource(owner, source))));
    }
    @RequireAuthenticated
    @PostMapping("/email/qualification/send-code")
    R<MailResult> qualificationCode(@RequestHeader("Authorization") String token, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token);
        return R.ok(security.sendQualificationCode(owner, token, mailSource(owner, request)));
    }
    @RequireAuthenticated
    @PutMapping("/email/qualification")
    R<PersonalSecurity.Changed> qualify(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.Confirm input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.qualifyEmail(owner, token, input.code(), source.traceId())));
    }
    @RequireAuthenticated
    @PostMapping("/mfa/email/send-code")
    R<MailResult> sendFactor(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.EmailCode input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token);
        return R.ok(security.sendFactorCode(owner, token, input.purpose(), mailSource(owner, request)));
    }
    @RequireAuthenticated
    @PutMapping("/mfa/email")
    R<PersonalSecurity.Changed> emailFactor(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.EmailFactor input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.emailFactor(owner, token, input, source.traceId())));
    }
    @RequireAuthenticated
    @PutMapping("/password")
    R<PersonalSecurity.Changed> password(@RequestHeader("Authorization") String token,
            @RequestBody SecurityInputs.ChangePassword input, HttpServletRequest request) {
        UUID owner = sessions.authenticate(token); var source = origins.from(request);
        return R.ok(verify(owner, source, () -> security.changePassword(owner, token, input, mailSource(owner, source))));
    }
    private <T> T verify(UUID owner, ClientOrigin source, Supplier<T> operation) {
        failures.check("login-mfa", owner.toString(), source.clientIp());
        try {
            T result = operation.get();
            // Do not clear the shared login count merely because a personal operation succeeded.
            return result;
        } catch (ApiException invalid) {
            if (invalid.errorCode() == SecurityError.VERIFICATION_FAILED || invalid.errorCode() == SecurityError.CODE_EXHAUSTED
                    || invalid.errorCode() == SecurityError.CODE_REPLAYED)
                failures.failed("login-mfa", owner.toString(), source.clientIp());
            throw invalid;
        }
    }
    private MailSource mailSource(UUID owner, HttpServletRequest request) { return mailSource(owner, origins.from(request)); }
    private MailSource mailSource(UUID owner, ClientOrigin origin) { return new MailSource(owner, origin.clientIp(), origin.traceId()); }
    private static String mask(String email) {
        if (email == null) return null;
        int at = email.indexOf('@');
        return email.charAt(0) + "_" + email.charAt(at - 1) + email.substring(at);
    }
}
