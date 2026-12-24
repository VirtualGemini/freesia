package com.freesia.system.audit.internal.login.query;

import com.freesia.system.audit.api.LoginFailures;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
class LoginFailureQueries implements LoginFailures {
    private final JdbcClient jdbc;

    LoginFailureQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override
    public Summary forAccount(UUID accountId) {
        return jdbc.sql("""
                SELECT count(*), max(event_time) FROM freesia.sys_login_log
                WHERE account_id=:id AND event_type='LOGIN' AND result=0
                """).param("id", accountId).query((rs, n) -> {
                    var latest = rs.getTimestamp(2);
                    return new Summary(rs.getLong(1), latest == null ? null : latest.toInstant());
                }).single();
    }
}
