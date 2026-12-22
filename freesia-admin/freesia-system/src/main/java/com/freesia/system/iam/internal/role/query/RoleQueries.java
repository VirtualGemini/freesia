package com.freesia.system.iam.internal.role.query;

import com.freesia.system.iam.internal.role.dto.RoleOption;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;

@Component
public class RoleQueries {
    private final JdbcClient jdbc;
    private final AuthorizationQueries authorization;

    public RoleQueries(JdbcClient jdbc,  AuthorizationQueries authorization) {
        this.jdbc = jdbc; this.authorization=authorization;
    }

    public List<String> roles(UUID id) {
        return jdbc.sql("""
                SELECT r.role_code FROM freesia.sys_role r JOIN freesia.sys_account_role ar ON ar.role_id=r.id
                JOIN freesia.sys_account a ON a.id=ar.account_id
                WHERE a.id=:id AND a.enabled AND NOT a.deleted AND r.enabled AND NOT r.deleted ORDER BY r.role_code
                """).param("id", id).query(String.class).list();
    }

    public List<RoleOption> assignableRoles(UUID actor, UUID target) {
        if (target != null) authorization.account(actor, "system:account:assign-role", target);
        return jdbc.sql("""
                SELECT id,role_code,role_name FROM freesia.sys_role
                WHERE enabled AND NOT deleted AND NOT built_in ORDER BY created_at DESC,id DESC
                """).query((rs, row) -> new RoleOption(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).list();
    }
}
