package com.freesia.system.iam.internal.session.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.session.service.SessionActivity;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ActivityController {
    private final Sessions sessions;
    private final SessionActivity activity;

    ActivityController(Sessions sessions, SessionActivity activity) {
        this.sessions = sessions;
        this.activity = activity;
    }

    @RequireAuthenticated
    @PostMapping("/api/session/activity")
    R<Void> report(@RequestHeader("Authorization") String token) {
        activity.report(sessions.current(token));
        return R.ok();
    }
}
