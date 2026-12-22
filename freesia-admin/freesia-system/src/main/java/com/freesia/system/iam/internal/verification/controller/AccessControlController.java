package com.freesia.system.iam.internal.verification.controller;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequirePermission;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies.AccessSettings;
import com.freesia.system.iam.internal.verification.service.AccessPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

@RestController
@Tag(name = "iam.message.openapi.access-control.tag")
class AccessControlController {
    private final Sessions sessions;
    private final AccessPolicy policy;

    AccessControlController(Sessions sessions, AccessPolicy policy) {
        this.sessions = sessions;
        this.policy = policy;
    }

    record PublicConfig(boolean forgotPasswordEnabled, List<String> loginMethods) {}
    record Change(Boolean enabled) {
        @JsonAnySetter public void unknown(String key, Object value) { throw new ApiException(CommonErrorCode.BAD_REQUEST); }
    }

    @Operation(summary = "iam.message.openapi.access-control.public-config")
    @GetMapping("/api/auth/access-config")
    R<PublicConfig> publicConfig() {
        var access = policy.publicAccess();
        var methods = new ArrayList<String>();
        if (access.passwordLoginEnabled()) methods.add("password");
        if (access.emailLoginEnabled()) methods.add("email_code");
        return R.ok(new PublicConfig(access.forgotPasswordEnabled(), methods));
    }

    @Operation(summary = "iam.message.openapi.access-control.get")
    @GetMapping("/api/settings/access-control")
    @RequirePermission(AccessPolicy.READ)
    R<AccessSettings> get(@RequestHeader("Authorization") String token) {
        return R.ok(policy.configured(sessions.authenticate(token)));
    }

    @Operation(summary = "iam.message.openapi.access-control.change")
    @PutMapping("/api/settings/access-control/forgot-password")
    @RequirePermission(AccessPolicy.CHANGE)
    R<Boolean> change(@RequestHeader("Authorization") String token, @RequestBody Change input) {
        return R.ok(policy.change(sessions.authenticate(token), AccessPolicy.CHANGE, input.enabled(), MDC.get("traceId")));
    }

    @Operation(summary = "iam.message.openapi.access-control.password")
    @PutMapping("/api/settings/access-control/password-login")
    @RequirePermission(AccessPolicy.PASSWORD)
    R<Boolean> changePassword(@RequestHeader("Authorization") String token, @RequestBody Change input) {
        return R.ok(policy.change(sessions.authenticate(token), AccessPolicy.PASSWORD, input.enabled(), MDC.get("traceId")));
    }

    @Operation(summary = "iam.message.openapi.access-control.email")
    @PutMapping("/api/settings/access-control/email-login")
    @RequirePermission(AccessPolicy.EMAIL)
    R<Boolean> changeEmail(@RequestHeader("Authorization") String token, @RequestBody Change input) {
        return R.ok(policy.change(sessions.authenticate(token), AccessPolicy.EMAIL, input.enabled(), MDC.get("traceId")));
    }
}
