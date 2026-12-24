package com.freesia.system.iam.internal.security.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.origin.service.ClientOrigins;
import com.freesia.system.iam.internal.security.service.SecuritySessions;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.iam.internal.session.service.RecentDevices;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@Tag(name = "iam.message.openapi.personal-security.tag")
@RequestMapping("/api/account/security")
class DeviceController {
    private final Sessions sessions;
    private final RecentDevices devices;
    private final SecuritySessions revocations;
    private final ClientOrigins origins;

    DeviceController(Sessions sessions, RecentDevices devices, SecuritySessions revocations, ClientOrigins origins) {
        this.sessions = sessions;
        this.devices = devices;
        this.revocations = revocations;
        this.origins = origins;
    }

    @ModelAttribute void protectResponse(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.personal-security.devices")
    @GetMapping("/devices")
    R<List<RecentDevices.Device>> devices(@RequestHeader("Authorization") String token) {
        return R.ok(devices.list(sessions.current(token)));
    }

    record Selection(String sessionId) {}

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.personal-security.sign-out")
    @PostMapping("/devices/sign-out")
    R<Void> signOut(@RequestHeader("Authorization") String token, @RequestBody Selection input,
                    HttpServletRequest request) {
        revocations.signOut(sessions.authenticate(token), token, input.sessionId(), origins.from(request).traceId());
        return R.ok();
    }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.personal-security.sign-out-all")
    @PostMapping("/devices/sign-out-all")
    R<Void> signOutAll(@RequestHeader("Authorization") String token, HttpServletRequest request) {
        revocations.signOutAll(sessions.authenticate(token), token, origins.from(request).traceId());
        return R.ok();
    }
}
