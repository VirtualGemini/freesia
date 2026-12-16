package com.freesia.system.notification.internal.account.query;

import com.freesia.system.notification.internal.account.dto.SenderAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Delivery-side read model; never returned by HTTP. Each attempt reads the current effective configuration. */
@Component
public class MailAccounts {
    private final JdbcClient jdbc;
    private static final String CONFIG = """
            SELECT a.*,g.enabled AS group_enabled FROM freesia.mail_account a
            JOIN freesia.mail_group g ON a.group_id=g.id WHERE NOT a.deleted AND NOT g.deleted
            """;
    public MailAccounts(JdbcClient jdbc) { this.jdbc = jdbc; }
    public List<SenderAccount> availableCandidates() {
        return jdbc.sql(CONFIG + """
                AND a.enabled AND g.enabled AND EXISTS (
                    SELECT 1 FROM freesia.mail_health h WHERE h.account_id=a.id AND h.config_version=a.config_version
                    AND h.trial_id IS NULL AND (h.avoid_until IS NULL OR h.avoid_until<=clock_timestamp()))
                """).query(MailAccounts::snapshot).list();
    }
    public List<SenderAccount> candidates() {
        return jdbc.sql(CONFIG + " AND a.enabled AND g.enabled ORDER BY a.priority,a.created_at,a.id").query(MailAccounts::snapshot).list();
    }
    public SenderAccount getForAttempt(UUID id, boolean test) {
        return jdbc.sql(CONFIG + " AND a.id=:id AND (:test OR (a.enabled AND g.enabled))").param("id",id).param("test",test)
                .query(MailAccounts::snapshot).optional().orElse(null);
    }
    private static SenderAccount snapshot(java.sql.ResultSet r, int n) throws java.sql.SQLException {
        return new SenderAccount(r.getObject("id",UUID.class),r.getObject("group_id",UUID.class),r.getString("name"),
                r.getString("username"),r.getString("secret_cipher"),r.getString("secret_key_version"),r.getString("from_address"),
                r.getString("from_name"),r.getString("reply_to"),r.getString("host"),r.getInt("port"),r.getString("tls_mode"),
                r.getInt("priority"),r.getBoolean("enabled"),r.getBoolean("group_enabled"),r.getLong("config_version"),r.getTimestamp("created_at").toInstant());
    }
}
