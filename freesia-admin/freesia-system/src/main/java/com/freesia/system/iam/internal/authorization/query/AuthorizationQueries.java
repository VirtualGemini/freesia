package com.freesia.system.iam.internal.authorization.query;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.DataRange;
import com.freesia.system.iam.internal.authorization.dto.PermissionProfile;
import com.freesia.framework.security.DataScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class AuthorizationQueries implements DataScope {
    private final JdbcClient jdbc;
    private final PermissionQueries permissions;

    public AuthorizationQueries(JdbcClient jdbc, PermissionQueries permissions) {
        this.jdbc = jdbc;
        this.permissions = permissions;
    }

    public void require(UUID actor, String permission) {
        if (actor == null || !permissions.permissionsOf(actor).contains(permission)) {
            throw new ApiException(CommonErrorCode.FORBIDDEN);
        }
    }

    public UUID organizationOf(UUID actor) {
        return jdbc.sql("SELECT organization_id FROM freesia.sys_account WHERE id=:id AND enabled AND NOT deleted")
                .param("id", actor).query((rs, row) -> rs.getObject(1, UUID.class)).optional().orElse(null);
    }

    @Override public DataRange resolve(UUID actor, String permission) {
        if (actor == null || permission == null || permission.isBlank()) throw new ApiException(CommonErrorCode.FORBIDDEN);
        var range = ranges(actor, permission).get(permission);
        if (range == null) throw new ApiException(CommonErrorCode.FORBIDDEN);
        return range;
    }

    public PermissionProfile profile(UUID actor) {
        return new PermissionProfile(ranges(actor, null), organizationOf(actor));
    }

    private Map<String, DataRange> ranges(UUID actor, String permission) {
        var rows = jdbc.sql("""
                SELECT r.id,r.data_scope,m.auth_mark,a.organization_id FROM freesia.sys_account a
                JOIN freesia.sys_account_role ar ON ar.account_id=a.id JOIN freesia.sys_role r ON r.id=ar.role_id
                JOIN freesia.sys_role_menu_permission p ON p.role_id=r.id
                JOIN freesia.sys_menu m ON m.id=p.menu_id
                WHERE a.id=:id AND a.enabled AND NOT a.deleted AND r.enabled AND NOT r.deleted
                AND m.enabled AND NOT m.deleted AND m.auth_mark IS NOT NULL
                """ + (permission == null ? "" : " AND m.auth_mark=:permission"));
        rows.param("id", actor);
        if (permission != null) rows.param("permission", permission);
        var byRole = new HashMap<UUID, DataRange>();
        var result = new LinkedHashMap<String, DataRange>();
        for (var row : rows.query((rs, n) -> new FunctionRole(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getObject(4, UUID.class))).list()) {
            var range = byRole.computeIfAbsent(row.id, id -> scope(actor, row));
            result.merge(row.permission, range, DataRange::union);
        }
        return result;
    }

    private record FunctionRole(UUID id, String scope, String permission, UUID organization) {}

    private DataRange scope(UUID actor, FunctionRole role) {
        String scope = role.scope;
        UUID organization = role.organization;
        return switch (scope) {
            case "ALL" -> DataRange.global(actor);
            case "SELF" -> new DataRange(actor, false, true, Set.of());
            case "CUSTOM_ORGS" -> new DataRange(actor, false, false, Set.copyOf(custom(role.id)));
            case "ORG" -> new DataRange(actor, false, false, organization == null ? Set.of() : Set.of(organization));
            case "SUB_ORG", "ORG_AND_SUB" -> {
                Set<UUID> ids = new HashSet<>();
                if (organization != null) {
                    ids.addAll(jdbc.sql("""
                            WITH RECURSIVE tree AS (
                                SELECT id FROM freesia.sys_organization WHERE id=:id
                                UNION ALL SELECT o.id FROM freesia.sys_organization o JOIN tree t ON o.parent_id=t.id)
                            SELECT id FROM tree
                            """).param("id", organization).query(UUID.class).list());
                    if (scope.equals("SUB_ORG")) ids.remove(organization);
                }
                yield new DataRange(actor, false, false, ids);
            }
            default -> throw new ApiException(CommonErrorCode.BAD_REQUEST);
        };
    }
    public List<UUID> custom(UUID role) {
        return jdbc.sql("SELECT organization_id FROM freesia.sys_role_scope_organization WHERE role_id=:id")
                .param("id", role).query(UUID.class).list();
    }
    public void account(UUID actor, String permission, UUID target) {
        require(actor, permission);
        boolean protectedTarget = jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM freesia.sys_bootstrap WHERE account_id=a.id) FROM freesia.sys_account a
                WHERE a.id=:id AND NOT deleted
                """).param("id", target).query(Boolean.class).optional()
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND));
        if (protectedTarget && !actor.equals(target) && !permission.equals("system:account:query")) {
            throw new ApiException(CommonErrorCode.FORBIDDEN);
        }
    }
}
