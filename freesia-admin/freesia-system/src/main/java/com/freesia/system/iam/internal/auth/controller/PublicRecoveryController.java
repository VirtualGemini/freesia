package com.freesia.system.iam.internal.auth.controller;

import com.freesia.common.result.R;
import com.freesia.system.iam.internal.origin.service.ClientOrigins;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.service.PasswordRecovery;
import com.freesia.system.iam.internal.security.service.PersonalSecurity;
import com.freesia.system.notification.api.MailSource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
class PublicRecoveryController {
    private final ClientOrigins origins;
    private final PasswordRecovery recovery;

    PublicRecoveryController(ClientOrigins origins, PasswordRecovery recovery) {
        this.origins = origins;
        this.recovery = recovery;
    }

    @PostMapping("/api/auth/forgot-password/code")
    R<Void> send(@RequestBody SecurityInputs.RecoveryEmail input, HttpServletRequest request) {
        recovery.send(input.email(), source(request));
        return R.ok();
    }

    @PostMapping("/api/auth/forgot-password/reset")
    R<PersonalSecurity.Changed> reset(@RequestBody SecurityInputs.Reset input, HttpServletRequest request) {
        return R.ok(recovery.reset(input, source(request)));
    }

    private MailSource source(HttpServletRequest request) {
        var origin = origins.from(request);
        return new MailSource(null, origin.clientIp(), origin.traceId());
    }
}
