package com.freesia.system.iam.internal.verification.controller;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequirePermission;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.iam.internal.verification.service.RecoveryPolicy;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
class AccessControlController {
    private final Sessions sessions;
    private final RecoveryPolicy policy;

    AccessControlController(Sessions sessions, RecoveryPolicy policy) {
        this.sessions = sessions;
        this.policy = policy;
    }

    record Config(boolean forgotPasswordEnabled) {}
    record PublicConfig(boolean forgotPasswordEnabled, List<String> loginMethods) {}
    record Change(Boolean enabled) {
        @JsonAnySetter public void unknown(String key, Object value) { throw new ApiException(CommonErrorCode.BAD_REQUEST); }
    }

    @GetMapping("/api/auth/access-config")
    R<PublicConfig> publicConfig() {
        return R.ok(new PublicConfig(policy.available(), List.of("password", "email_code")));
    }

    @GetMapping("/api/settings/access-control")
    @RequirePermission(RecoveryPolicy.READ)
    R<Config> get(@RequestHeader("Authorization") String token) {
        return R.ok(new Config(policy.configured(sessions.authenticate(token))));
    }

    @PutMapping("/api/settings/access-control/forgot-password")
    @RequirePermission(RecoveryPolicy.CHANGE)
    R<Boolean> change(@RequestHeader("Authorization") String token, @RequestBody Change input) {
        return R.ok(policy.change(sessions.authenticate(token), input.enabled(), MDC.get("traceId")));
    }
}
