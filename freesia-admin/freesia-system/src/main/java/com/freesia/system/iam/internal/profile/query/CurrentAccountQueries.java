package com.freesia.system.iam.internal.profile.query;

import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.profile.dto.AccountInfo;
import com.freesia.system.iam.internal.authorization.query.PermissionQueries;
import com.freesia.system.iam.internal.role.query.RoleQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class CurrentAccountQueries {
    private final JdbcClient jdbc;
    private final RoleQueries roles;
    private final PermissionQueries permissions;

    public CurrentAccountQueries(JdbcClient jdbc, RoleQueries roles, PermissionQueries permissions) {
        this.jdbc = jdbc;
        this.roles = roles;
        this.permissions = permissions;
    }

    public static String avatar(UUID account, UUID file) {
        return file == null ? null : "/api/account/avatar/" + account + "/" + file;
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
