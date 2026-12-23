package com.freesia.system.iam.internal.account.query;

import com.freesia.system.audit.api.AuditAuthority.Subject;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.account.dto.AccountCredential;
import com.freesia.system.iam.internal.account.dto.AccountInfo;
import com.freesia.system.iam.internal.account.dto.AccountSessionState;
import com.freesia.system.iam.internal.authorization.query.PermissionQueries;
import com.freesia.system.iam.internal.role.query.RoleQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
public class AccountQueries {
    private final JdbcClient jdbc;
    private final RoleQueries roles;
    private final PermissionQueries permissions;

    public AccountQueries(JdbcClient jdbc, RoleQueries roles, PermissionQueries permissions) {
        this.jdbc = jdbc;
        this.roles = roles;
        this.permissions = permissions;
    }

    /** A username can itself look like an email. Resolve exactly one account before checking its password. */
    public Optional<AccountCredential> credential(String identifier, String normalizedEmail) {
        return jdbc.sql("""
                SELECT id, username, password_hash, enabled, deleted FROM freesia.sys_account
                WHERE NOT deleted AND id = COALESCE(
                    (SELECT id FROM freesia.sys_account WHERE username=:identifier AND NOT deleted),
                    (SELECT account_id FROM freesia.sys_account_security
                     WHERE security_email=:email))
                """).param("identifier", identifier).param("email", normalizedEmail)
                .query((rs, row) -> new AccountCredential(rs.getObject("id", UUID.class),
                        rs.getString("username"), rs.getString("password_hash"), rs.getBoolean("enabled"), rs.getBoolean("deleted"))).optional();
    }

    /** A newly assigned exact username takes precedence over an in-flight email lookup. */
    public boolean usernameExists(String username) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM freesia.sys_account WHERE username=:username AND NOT deleted)")
                .param("username", username).query(Boolean.class).single();
    }

    public boolean active(UUID id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM freesia.sys_account WHERE id=:id AND enabled AND NOT deleted)")
                .param("id", id).query(Boolean.class).single();
    }

    public record Identity(String username, UUID organization, long version, boolean active) {
        public Subject subject(UUID id, String session) { return new Subject(id, username, organization, session); }
    }

    public Optional<Identity> identity(UUID id) {
        return jdbc.sql("""
                SELECT username, organization_id, session_version, enabled AND NOT deleted
                FROM freesia.sys_account WHERE id=:id
                """).param("id", id).query((rs, row) -> new Identity(rs.getString(1), rs.getObject(2, UUID.class),
                        rs.getLong(3), rs.getBoolean(4))).optional();
    }

    /** Serialize issuance/rotation with management writes; caller must hold a transaction. */
    public AccountSessionState lock(UUID id) {
        return jdbc.sql("SELECT enabled,deleted,session_version,password_hash FROM freesia.sys_account WHERE id=:id FOR UPDATE")
                .param("id", id).query((rs, row) -> new AccountSessionState(rs.getBoolean(1), rs.getBoolean(2),
                        rs.getLong(3), rs.getString(4))).optional()
                .orElseThrow(() -> new ApiException(IamErrorCode.SESSION_INVALID));
    }

    public static String avatar(UUID account, UUID file) {
        return file == null ? null : "/api/account/avatar/" + account + "/" + file;
    }
    public Optional<String> timeZone(UUID id) {
        return jdbc.sql("SELECT time_zone FROM freesia.sys_profile WHERE account_id=:id AND time_zone IS NOT NULL")
                .param("id", id).query(String.class).optional();
    }

    public AccountInfo current(UUID id) {
        return jdbc.sql("""
                SELECT a.id, a.username, p.email, p.phone, p.language, p.time_zone, p.nickname, p.avatar_file_id,
                    a.organization_id, o.name organization_name
                FROM freesia.sys_account a LEFT JOIN freesia.sys_profile p ON p.account_id=a.id
                LEFT JOIN freesia.sys_organization o ON o.id=a.organization_id
                WHERE a.id=:id AND a.enabled AND NOT a.deleted
                """).param("id", id).query((rs, row) -> new AccountInfo(id, rs.getString("username"), rs.getString("email"),
                        rs.getString("phone"), avatar(id, rs.getObject("avatar_file_id", UUID.class)), rs.getString("language"), rs.getString("time_zone"),
                        roles.roles(id), permissions.permissionsOf(id), rs.getObject("organization_id", UUID.class),
                        rs.getString("organization_name"), rs.getString("nickname")))
                .optional().orElseThrow(() -> new ApiException(IamErrorCode.SESSION_INVALID));
    }
}
