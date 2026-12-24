package com.freesia.system.iam.internal.auth.controller;

import com.freesia.common.result.R;
import com.freesia.system.iam.internal.auth.config.BrowserCredentials;
import com.freesia.system.iam.internal.auth.dto.LoginRequest;
import com.freesia.system.iam.internal.auth.dto.LoginResult;
import com.freesia.system.iam.internal.auth.service.PasswordLogin;
import com.freesia.system.iam.internal.origin.service.ClientOrigins;
import com.freesia.system.iam.internal.security.dto.EmailCodeResult;
import com.freesia.system.iam.internal.session.dto.SessionCredentials;
import com.freesia.system.iam.internal.session.service.Sessions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "iam.message.openapi.authentication.tag")
class AuthenticationController {
    private final PasswordLogin login;
    private final Sessions sessions;
    private final ClientOrigins origins;
    private final ApplicationEventPublisher events;
    private final BrowserSessions browser;
    private final com.freesia.system.iam.internal.auth.service.FactorLogin factors;
    private final com.freesia.system.iam.internal.security.service.PersonalSecurity security;
    private final com.freesia.system.iam.internal.security.service.SecurityProofs proofs;
    private final com.freesia.system.iam.internal.verification.service.VerificationFailures failures;
    AuthenticationController(PasswordLogin login, Sessions sessions, ClientOrigins origins, ApplicationEventPublisher events,
                             BrowserSessions browser, com.freesia.system.iam.internal.auth.service.FactorLogin factors,
                             com.freesia.system.iam.internal.security.service.PersonalSecurity security,
                             com.freesia.system.iam.internal.security.service.SecurityProofs proofs,
                             com.freesia.system.iam.internal.verification.service.VerificationFailures failures) {
        this.factors=factors; this.security=security; this.proofs=proofs; this.failures=failures;
        this.login = login; this.sessions = sessions;
        this.origins = origins; this.events = events; this.browser = browser;
    }
    // Only the public access view can leave the server, never SessionCredentials itself.
    private record PasswordLoginResponse(int code, String msg,
            @Schema(oneOf = {SessionCredentials.Access.class, LoginResult.Challenge.class}) Object data) {}

    @Operation(summary = "iam.message.openapi.authentication.login",
            description = "iam.message.openapi.authentication.login-description")
    @ApiResponse(responseCode = "200", description = "OK", content =
            @Content(schema = @Schema(implementation = PasswordLoginResponse.class)))
    @ApiResponse(responseCode = "429", ref = "#/components/responses/Error429")
    @ApiResponse(responseCode = "503", ref = "#/components/responses/Error503")
    @PostMapping("/api/auth/login")
    R<Object> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http, HttpServletResponse response) {
        return R.ok(expose(login.login(request.userName(), request.password(), origins.from(http)), response));
    }
    private Object expose(LoginResult result, HttpServletResponse response) {
        return result.challenge()!=null ? result.challenge() : browser.install(result.credentials(),response);
    }
    @Schema(name = "ChallengeInput")
    record Challenge(String challenge, String factor, String code) {
        @Override public String toString() { return "ChallengeInput[redacted]"; }
    }
    record EmailLogin(String email, String code) {
        @Override public String toString() { return "EmailLogin[redacted]"; }
    }
    @Operation(summary = "iam.message.openapi.authentication.verify")
    @ApiResponse(responseCode = "200", description = "OK", content =
            @Content(schema = @Schema(ref = "#/components/schemas/RAccess")))
    @PostMapping("/api/auth/mfa/challenge/verify")
    R<Object> verify(@RequestBody Challenge request, HttpServletRequest http, HttpServletResponse response) {
        return R.ok(expose(factors.verify(request.challenge(),request.factor(),request.code(),origins.from(http)),response));
    }
    @Operation(summary = "iam.message.openapi.authentication.send-factor")
    @PostMapping("/api/auth/mfa/challenge/send-code")
    R<EmailCodeResult> sendFactor(@RequestBody Challenge request, HttpServletRequest http) {
        var origin=origins.from(http);
        var proof=proofs.peek(request.challenge());
        if (!"LOGIN".equals(proof.purpose())) throw new com.freesia.common.error.ApiException(
                com.freesia.system.iam.internal.security.dto.SecurityError.PROOF_INVALID);
        failures.check("login-mfa",proof.account().toString(),origin.clientIp());
        return R.ok(security.sendLoginFactorCode(request.challenge(),
                new com.freesia.system.notification.api.MailSource(null,origin.clientIp(),origin.traceId())));
    }
    @Operation(summary = "iam.message.openapi.authentication.send-direct")
    @PostMapping("/api/auth/login-code/send")
    R<Void> sendDirect(@RequestBody EmailLogin request, HttpServletRequest http) {
        factors.sendDirect(request.email(),origins.from(http));
        return R.ok();
    }
    @Operation(summary = "iam.message.openapi.authentication.direct",
            description = "iam.message.openapi.authentication.direct-description")
    @ApiResponse(responseCode = "200", description = "OK", content =
            @Content(schema = @Schema(ref = "#/components/schemas/RAccess")))
    @PostMapping("/api/auth/login-code/login")
    R<Object> direct(@RequestBody EmailLogin request, HttpServletRequest http, HttpServletResponse response) {
        return R.ok(expose(factors.direct(request.email(),request.code(),origins.from(http)),response));
    }
    @Operation(summary = "iam.message.openapi.authentication.refresh",
            description = "iam.message.openapi.authentication.refresh-description")
    @SecurityRequirement(name = "RefreshCookie")
    @Parameter(name = BrowserCredentials.SESSION_HEADER, in = ParameterIn.HEADER, schema = @Schema(type = "string"))
    @ApiResponse(responseCode = "200", description = "OK", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", ref = "#/components/responses/Error401")
    @PostMapping("/api/auth/refresh")
    R<SessionCredentials.Access> refresh(HttpServletRequest http, HttpServletResponse response) {
        return R.ok(browser.install(sessions.refresh(browser.refresh(http), browser.expectedSession(http)), response));
    }
    @Operation(summary = "iam.message.openapi.authentication.logout",
            description = "iam.message.openapi.authentication.logout-description")
    @SecurityRequirement(name = "RefreshCookie")
    @Parameter(name = BrowserCredentials.SESSION_HEADER, in = ParameterIn.HEADER, schema = @Schema(type = "string"))
    @ApiResponse(responseCode = "200", description = "OK", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", ref = "#/components/responses/Error401")
    @PostMapping("/api/auth/logout")
    R<Void> logout(@RequestHeader(value = "Authorization", required = false) String token, HttpServletRequest http,
                   HttpServletResponse response) {
        var logout = sessions.beginLogout(token, browser.refresh(http), browser.expectedSession(http), origins.from(http));
        events.publishEvent(logout.audit());
        if (logout.clearCookie()) browser.clear(response);
        return R.ok();
    }
}
