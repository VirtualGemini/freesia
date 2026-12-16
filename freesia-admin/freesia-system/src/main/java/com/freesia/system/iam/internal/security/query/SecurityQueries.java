package com.freesia.system.iam.internal.security.query;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.security.dto.ManagedEmail;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.security.dto.SecurityState;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

@Component
public class SecurityQueries {
    private final JdbcClient jdbc;
    public SecurityQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    public SecurityState state(UUID accountId) { return record(accountId).state(); }

    public SecurityRecord record(UUID accountId) {
        return jdbc.sql("""
                SELECT a.id,a.username,a.password_hash,a.password_changed_at,a.session_version,COALESCE(p.language,'zh') language,
                       s.security_email,s.email_verified_at,s.email_login_verified_at,
                       COALESCE(s.email_mfa,false) email_mfa,s.binding_id,s.totp_cipher,s.key_version,
                       COALESCE(s.security_version,0) security_version,
                       (SELECT count(*) FROM freesia.sys_totp_recovery_code r
                        WHERE r.account_id=a.id AND r.binding_id=s.binding_id AND r.used_at IS NULL) recovery_remaining
                FROM freesia.sys_account a LEFT JOIN freesia.sys_profile p ON p.account_id=a.id
                LEFT JOIN freesia.sys_account_security s ON s.account_id=a.id
                WHERE a.id=:id AND a.enabled AND NOT a.deleted
                """).param("id", accountId).query((rs, row) -> {
            UUID binding = rs.getObject("binding_id", UUID.class);
            var state = new SecurityState(accountId, rs.getString("security_email"), instant(rs, "email_verified_at"),
                    instant(rs, "email_login_verified_at"), rs.getBoolean("email_mfa"), binding != null,
                    binding, rs.getLong("security_version"), rs.getInt("recovery_remaining"), instant(rs, "password_changed_at"));
            return new SecurityRecord(accountId, rs.getString("username"), rs.getString("language"),
                    rs.getString("password_hash"), rs.getLong("session_version"), state,
                    rs.getString("totp_cipher"), rs.getString("key_version"));
        }).optional().orElseThrow(() -> new ApiException(IamErrorCode.SESSION_INVALID));
    }

    /** The management path also supports disabled targets. Never use it to authenticate a user. */
    public ManagedEmail managedEmail(UUID id) {
        return jdbc.sql("""
                SELECT s.security_email, s.email_verified_at IS NOT NULL, s.email_mfa, s.security_version,
                       COALESCE(p.language,'zh')
                FROM freesia.sys_account a LEFT JOIN freesia.sys_account_security s ON s.account_id=a.id
                LEFT JOIN freesia.sys_profile p ON p.account_id=a.id WHERE a.id=:id AND NOT a.deleted
                """).param("id", id).query((rs, row) -> new ManagedEmail(rs.getString(1), rs.getBoolean(2),
                        rs.getBoolean(3), rs.getLong(4), rs.getString(5))).single();
    }

    public Optional<UUID> recoveryAccount(String normalized) {
        return jdbc.sql("""
                SELECT s.account_id FROM freesia.sys_account_security s
                JOIN freesia.sys_account a ON a.id=s.account_id
                WHERE s.security_email=:email AND s.email_verified_at IS NOT NULL AND a.enabled AND NOT a.deleted
                """).param("email", normalized).query(UUID.class).optional();
    }

    public Optional<UUID> emailLoginAccount(String normalized) {
        return jdbc.sql("""
                SELECT s.account_id FROM freesia.sys_account_security s
                JOIN freesia.sys_account a ON a.id=s.account_id
                WHERE s.security_email=:email AND s.email_verified_at IS NOT NULL
                  AND s.email_login_verified_at IS NOT NULL AND a.enabled AND NOT a.deleted
                """).param("email", normalized).query(UUID.class).optional();
    }

    public boolean emailAvailable(UUID accountId, String normalized) {
        return !jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM freesia.sys_account_security s
                WHERE s.security_email=:email AND s.account_id<>:id)
                """).param("email", normalized).param("id", accountId).query(Boolean.class).single();
    }

    public record EncryptedBinding(UUID account, UUID binding, String cipher, String keyVersion) {
        @Override public String toString() { return "EncryptedBinding[redacted]"; }
    }
    public List<UUID> rotationCandidates(String fromVersion, UUID after, int limit) {
        return jdbc.sql("""
                SELECT account_id FROM freesia.sys_account_security
                WHERE key_version=:version AND binding_id IS NOT NULL
                  AND (:after::uuid IS NULL OR account_id>:after::uuid)
                ORDER BY account_id LIMIT :limit
                """).param("version", fromVersion).param("after", after).param("limit", limit).query(UUID.class).list();
    }
    public Optional<EncryptedBinding> encryptedBinding(UUID accountId) {
        return jdbc.sql("""
                SELECT account_id,binding_id,totp_cipher,key_version FROM freesia.sys_account_security
                WHERE account_id=:id AND binding_id IS NOT NULL
                """).param("id", accountId).query((rs, row) -> new EncryptedBinding(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4))).optional();
    }
    public long keyVersionCount(String version) {
        return jdbc.sql("SELECT count(*) FROM freesia.sys_account_security WHERE key_version=:version AND binding_id IS NOT NULL")
                .param("version", version).query(Long.class).single();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
