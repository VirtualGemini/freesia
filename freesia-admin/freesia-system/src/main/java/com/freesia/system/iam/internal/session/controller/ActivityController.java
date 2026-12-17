package com.freesia.system.iam.internal.session.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.session.service.SessionActivity;
import com.freesia.system.iam.internal.session.service.Sessions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "iam.message.openapi.activity.tag")
class ActivityController {
    private final Sessions sessions;
    private final SessionActivity activity;

    ActivityController(Sessions sessions, SessionActivity activity) {
        this.sessions = sessions;
        this.activity = activity;
    }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.activity.report")
    @PostMapping("/api/session/activity")
    R<Void> report(@RequestHeader("Authorization") String token) {
        activity.report(sessions.current(token));
        return R.ok();
    }
}
