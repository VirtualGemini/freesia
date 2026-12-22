package com.freesia.system.iam.internal.verification.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.framework.security.RequirePermission;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.iam.internal.verification.dto.PolicyChange;
import com.freesia.system.iam.internal.verification.dto.VerificationPolicy;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import com.freesia.system.iam.internal.verification.service.ChangeVerificationPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@Tag(name = "iam.message.openapi.verification.tag")
class VerificationController {
    private final Sessions sessions;
    private final GlobalResourceAccess access;
    private final VerificationPolicies policies;
    private final ChangeVerificationPolicy changes;
    VerificationController(Sessions sessions, GlobalResourceAccess access, VerificationPolicies policies, ChangeVerificationPolicy changes) {
        this.sessions=sessions;this.access=access;this.policies=policies;this.changes=changes;
    }
    @Operation(summary = "iam.message.openapi.verification.list")
    @GetMapping("/api/settings/verification-settings")
    @RequirePermission("system:verification:query")
    R<List<VerificationPolicy>> list(@RequestHeader("Authorization") String token) {
        access.requirePermission(sessions.authenticate(token), "system:verification:query");
        return R.ok(policies.all());
    }
    @Operation(summary = "iam.message.openapi.verification.ip")
    @GetMapping("/api/settings/verification-ip")
    @RequirePermission("system:verification:query")
    R<com.freesia.system.iam.internal.verification.dto.IpPolicy> ip(@RequestHeader("Authorization") String token) {
        access.requirePermission(sessions.authenticate(token), "system:verification:query");
        return R.ok(policies.ip());
    }
    @Operation(summary = "iam.message.openapi.verification.update-ip")
    @PutMapping("/api/settings/verification-ip")
    @RequirePermission("system:verification:update")
    R<Boolean> ip(@RequestHeader("Authorization") String token, @RequestBody com.freesia.system.iam.internal.verification.dto.IpPolicyChange input) {
        return R.ok(changes.changeIp(sessions.authenticate(token), input, org.slf4j.MDC.get("traceId")));
    }
    @Operation(summary = "iam.message.openapi.verification.save")
    @PutMapping("/api/settings/verification-settings/{scene}")
    @RequirePermission("system:verification:update")
    R<Boolean> save(@RequestHeader("Authorization") String token, @PathVariable String scene, @RequestBody PolicyChange input) {
        return R.ok(changes.change(sessions.authenticate(token), scene, input, org.slf4j.MDC.get("traceId")));
    }
}
