package com.freesia.system.audit.internal.login.query;

import com.freesia.system.audit.api.ClientAgent;
import com.freesia.system.audit.internal.location.service.LocationLocalizer;
import com.freesia.system.audit.api.DeviceHistory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Component
class DeviceHistoryQueries implements DeviceHistory {
    private final JdbcClient jdbc;
    private final LocationLocalizer locations;

    DeviceHistoryQueries(JdbcClient jdbc, LocationLocalizer locations) {
        this.jdbc = jdbc;
        this.locations = locations;
    }

    @Override
    public List<SignIn> recent(UUID owner, Collection<String> active) {
        // Include all still-valid sessions, even those older than the recent history window.
        return jdbc.sql("""
                WITH logins AS NOT MATERIALIZED (
                    SELECT session_id,event_time,id,user_agent,country_code,country_name,province_name,city_name
                    FROM freesia.sys_login_log WHERE account_id=:owner AND event_type='LOGIN'
                        AND result=1 AND session_id IS NOT NULL
                )
                SELECT * FROM logins WHERE session_id IN (:active)
                UNION ALL
                (SELECT * FROM logins WHERE session_id NOT IN (:active)
                    ORDER BY event_time DESC,id DESC LIMIT 10)
                ORDER BY event_time DESC,id DESC
                """).param("owner", owner).param("active", active).query((rs, n) -> {
                    String code = rs.getString("country_code");
                    var names = locations.localize(code, new LocationLocalizer.Names(rs.getString("country_name"),
                            rs.getString("province_name"), rs.getString("city_name")));
                    return new SignIn(rs.getString("session_id"), rs.getTimestamp("event_time").toInstant(),
                            ClientAgent.read(rs.getString("user_agent")), code, names.country(), names.province(), names.city());
                }).list();
    }
}
