package com.freesia.system.iam.internal.security.service;

import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class SecuritySessions {
    private final SecurityActions actions;
    private final Sessions sessions;
    private final SecurityWrites writes;

    public SecuritySessions(SecurityActions actions, Sessions sessions, SecurityWrites writes) {
        this.actions = actions;
        this.sessions = sessions;
        this.writes = writes;
    }

    public void signOut(UUID owner, String access, String sessionId, String trace) {
        actions.run(owner, access, "iam:security:session-revoke", trace, current -> {
            sessions.revokeOwned(owner, current.sessionVersion(), sessionId);
            return null;
        });
    }

    public void signOutAll(UUID owner, String access, String trace) {
        actions.run(owner, access, "iam:security:sessions-revoke", trace, current -> {
            revokeGeneration(owner);
            return null;
        });
    }

    /** Disabling TOTP retains the current session and its deadline, so its generation must not change. */
    void revokeOthers(UUID owner, String access) {
        sessions.revokeOthers(owner, access);
    }

    /** Caller holds the account lock. Revoked Valkey sessions stay revoked even on a subsequent rollback. */
    public void revokeGeneration(UUID owner) {
        sessions.revokeAll(owner);
        writes.revokeGeneration(owner);
    }
}
