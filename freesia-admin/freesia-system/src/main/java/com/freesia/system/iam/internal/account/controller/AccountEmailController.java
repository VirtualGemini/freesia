package com.freesia.system.iam.internal.account.controller;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.origin.service.ClientOrigins;
import com.freesia.system.iam.internal.security.service.ManageSecurityEmail;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.notification.api.MailSource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
class AccountEmailController {
    private final ManageSecurityEmail emails;
    private final Sessions sessions;
    private final ClientOrigins origins;

    AccountEmailController(ManageSecurityEmail emails, Sessions sessions, ClientOrigins origins) {
        this.emails = emails;
        this.sessions = sessions;
        this.origins = origins;
    }

    /** Only an explicit JSON null clears the email. Omission is never a clear command. */
    record Change(@JsonProperty(required = true) String email, Long securityVersion) {
        @JsonAnySetter public void rejectUnknown(String key, Object value) {
            throw new IllegalArgumentException("Unsupported security email field");
        }
        @Override public String toString() { return "Change[redacted]"; }
    }

    @RequireAuthenticated
    @PutMapping("/api/account/{id}/security/email")
    R<ManageSecurityEmail.Result> change(@RequestHeader("Authorization") String token, @PathVariable UUID id,
                                        @RequestBody Change input, HttpServletRequest request) {
        UUID actor = sessions.authenticate(token);
        var origin = origins.from(request);
        return R.ok(emails.change(id, input.email(), input.securityVersion(),
                new MailSource(actor, origin.clientIp(), origin.traceId())));
    }
}
