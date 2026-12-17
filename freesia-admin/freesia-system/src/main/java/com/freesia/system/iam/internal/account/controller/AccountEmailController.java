package com.freesia.system.iam.internal.account.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.origin.service.ClientOrigins;
import com.freesia.system.iam.internal.security.dto.ManagedEmailResult;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.service.ManageSecurityEmail;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.notification.api.MailSource;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@Tag(name = "iam.message.openapi.account-email.tag")
class AccountEmailController {
    private final ManageSecurityEmail emails;
    private final Sessions sessions;
    private final ClientOrigins origins;

    AccountEmailController(ManageSecurityEmail emails, Sessions sessions, ClientOrigins origins) {
        this.emails = emails;
        this.sessions = sessions;
        this.origins = origins;
    }

    @ModelAttribute void protectResponse(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.account-email.change")
    @PutMapping("/api/account/{id}/security/email")
    R<ManagedEmailResult> change(@RequestHeader("Authorization") String token, @PathVariable UUID id,
                                 @RequestBody SecurityInputs.ManagedEmailChange input, HttpServletRequest request) {
        UUID actor = sessions.authenticate(token);
        var origin = origins.from(request);
        return R.ok(emails.change(id, input.email(), input.securityVersion(),
                new MailSource(actor, origin.clientIp(), origin.traceId())));
    }
}
