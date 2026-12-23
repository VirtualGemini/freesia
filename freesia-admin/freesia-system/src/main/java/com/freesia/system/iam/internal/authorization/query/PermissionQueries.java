package com.freesia.system.iam.internal.authorization.query;

import com.freesia.framework.security.AuthorizationSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

@Component
public class PermissionQueries implements AuthorizationSource {
    private final JdbcClient jdbc;

    public PermissionQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    // A disabled directory suppresses its entire subtree. Walking down from roots also
    // excludes orphaned/cyclic nodes without granting an ancestor's own auth mark.
    public static final String ACTIVE_NODES = """
            WITH RECURSIVE active_nodes(id) AS (
                SELECT id FROM freesia.sys_menu WHERE parent_id IS NULL AND enabled AND NOT deleted
                UNION ALL
                SELECT child.id FROM freesia.sys_menu child JOIN active_nodes parent ON child.parent_id=parent.id
                WHERE child.enabled AND NOT child.deleted
            )
            """;

    public static final String EFFECTIVE_GRANTS = ACTIVE_NODES + """
            , effective_grants AS (
                SELECT r.id role_id,r.data_scope,a.organization_id,m.id,m.parent_id,m.menu_type,m.auth_mark
                FROM freesia.sys_account a
                JOIN freesia.sys_account_role ar ON ar.account_id=a.id
                JOIN freesia.sys_role r ON r.id=ar.role_id
                JOIN freesia.sys_role_menu_permission rm ON rm.role_id=r.id
                JOIN freesia.sys_menu m ON m.id=rm.menu_id
                JOIN active_nodes active ON active.id=m.id
                WHERE a.id=:id AND a.enabled AND NOT a.deleted AND r.enabled AND NOT r.deleted
            )
            """;

    @Override
    public Set<String> permissionsOf(UUID id) {
        return new LinkedHashSet<>(jdbc.sql(EFFECTIVE_GRANTS + """
                SELECT DISTINCT auth_mark FROM effective_grants WHERE auth_mark IS NOT NULL ORDER BY auth_mark
                """).param("id", id).query(String.class).list());
    }
}
