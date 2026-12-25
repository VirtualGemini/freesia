package com.freesia.system.audit.internal.login.query;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public final class LogoutReceipts {
    private final JdbcClient jdbc;

    public LogoutReceipts(JdbcClient jdbc) { this.jdbc = jdbc; }

    public boolean confirms(UUID account, String session) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT FROM freesia.sys_login_log
                    WHERE event_type='LOGOUT' AND session_id=:session AND account_id=:account
                      AND result=1 AND outcome_code='SUCCESS')
                """).param("session", session).param("account", account).query(Boolean.class).single();
    }
}
