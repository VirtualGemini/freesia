package com.freesia.system.iam.internal.auth.controller;

import com.freesia.common.result.R;
import com.freesia.system.iam.internal.origin.service.ClientOrigins;
import com.freesia.system.iam.internal.security.dto.SecurityChange;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.service.PasswordRecovery;
import com.freesia.system.notification.api.MailSource;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "iam.message.openapi.public-recovery.tag")
class PublicRecoveryController {
    private final ClientOrigins origins;
    private final PasswordRecovery recovery;

    PublicRecoveryController(ClientOrigins origins, PasswordRecovery recovery) {
        this.origins = origins;
        this.recovery = recovery;
    }

    @Operation(summary = "iam.message.openapi.public-recovery.send")
    @PostMapping("/api/auth/forgot-password/code")
    R<Void> send(@RequestBody SecurityInputs.RecoveryEmail input, HttpServletRequest request) {
        recovery.send(input.email(), source(request));
        return R.ok();
    }

    @Operation(summary = "iam.message.openapi.public-recovery.reset")
    @PostMapping("/api/auth/forgot-password/reset")
    R<SecurityChange> reset(@RequestBody SecurityInputs.Reset input, HttpServletRequest request) {
        return R.ok(recovery.reset(input, source(request)));
    }

    private MailSource source(HttpServletRequest request) {
        var origin = origins.from(request);
        return new MailSource(null, origin.clientIp(), origin.traceId());
    }
}
