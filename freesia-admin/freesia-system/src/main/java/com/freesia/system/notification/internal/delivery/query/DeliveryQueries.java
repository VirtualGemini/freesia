package com.freesia.system.notification.internal.delivery.query;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.util.Optional;
import java.util.UUID;

@Component
public final class DeliveryQueries {
    private final JdbcClient jdbc;
    public DeliveryQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** Multiple healthy admissions may share this row. The selected generation cannot enter avoidance
     * between this read and the pre-send commit. No lock survives into SMTP, or is kept on skipped rows. */
    public Optional<Long> normalGeneration(UUID account, long version) {
        return jdbc.sql("""
                SELECT epoch FROM freesia.mail_health WHERE account_id=:account AND config_version=:version
                  AND trial_id IS NULL AND avoid_until IS NULL FOR SHARE
                """).param("account", account).param("version", version).query(Long.class).optional();
    }
}
