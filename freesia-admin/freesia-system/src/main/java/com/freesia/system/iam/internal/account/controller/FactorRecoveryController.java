package com.freesia.system.iam.internal.account.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequirePermission;
import com.freesia.system.iam.internal.security.service.AdminSecurityRecovery;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
class FactorRecoveryController {
    private final Sessions sessions;
    private final AdminSecurityRecovery recovery;
    FactorRecoveryController(Sessions sessions, AdminSecurityRecovery recovery) { this.sessions=sessions; this.recovery=recovery; }
    record Declaration(String reason, boolean identityVerified) {}
    @PutMapping("/api/account/{id}/security/mfa/totp/disable")
    @RequirePermission("system:account:reset-totp")
    R<Boolean> reset(@RequestHeader("Authorization") String token, @PathVariable UUID id, @RequestBody Declaration input) {
        return R.ok(recovery.resetTotp(sessions.authenticate(token),id,input.reason(),input.identityVerified(),org.slf4j.MDC.get("traceId")));
    }
    @PutMapping("/api/account/{id}/security/mfa/email/disable")
    @RequirePermission("system:account:disable-email-mfa")
    R<Boolean> disableEmail(@RequestHeader("Authorization") String token, @PathVariable UUID id, @RequestBody Declaration input) {
        return R.ok(recovery.disableEmail(sessions.authenticate(token),id,input.reason(),input.identityVerified(),org.slf4j.MDC.get("traceId")));
    }
}
