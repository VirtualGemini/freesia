package com.freesia.system.iam.internal.role.query;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.role.dto.RoleDeletionImpact.Member;
import com.freesia.system.iam.internal.authorization.query.PermissionQueries;
import com.freesia.system.iam.internal.role.dto.RoleDeletionImpact.RoleImpact;
import com.freesia.system.iam.internal.role.dto.RoleDeletionSnapshot;
import com.freesia.system.iam.internal.role.dto.RoleDeletionSnapshot.Binding;
import com.freesia.system.iam.internal.role.dto.RoleDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

@Component
public class RoleDeletionQueries {
    private final JdbcClient jdbc;
    private final RoleManagementQueries roles;
    private final PermissionQueries authorization;

    public RoleDeletionQueries(JdbcClient jdbc, RoleManagementQueries roles, PermissionQueries authorization) {
        this.jdbc = jdbc;
        this.roles = roles;
        this.authorization = authorization;
    }

    /** Call only while holding the IAM management lock, for both preview and execution. */
    public RoleDeletionSnapshot snapshot(UUID actor, List<UUID> ids) {
        var definitions = new ArrayList<RoleDetail>();
        var impacts = new ArrayList<RoleImpact>();
        var visible = new LinkedHashMap<UUID, Member>();
        boolean complete = authorization.permissionsOf(actor).contains("system:account:query");
        for (UUID id : ids) {
            RoleDetail role = roles.detail(id);
            if (role.type() == 0) throw new ApiException(IamErrorCode.EXCLUSIVE_OWNER);
            definitions.add(new RoleDetail(role.roleId(), role.roleCode(), role.roleName(), role.description(), role.enabled(),
                    role.type(), role.dataScope(), role.customOrganizationIds().stream().sorted().toList(),
                    role.menuIds(), role.createTime(), role.updateTime()));
            if (!complete) {
                impacts.add(new RoleImpact(id, role.roleCode(), role.roleName(), List.of(), 0));
                continue;
            }
            var members = jdbc.sql("""
                    SELECT a.id,a.username,p.nickname FROM freesia.sys_account_role ar
                    JOIN freesia.sys_account a ON a.id=ar.account_id
                    LEFT JOIN freesia.sys_profile p ON p.account_id=a.id
                    WHERE ar.role_id=:role AND NOT a.deleted ORDER BY a.username,a.id
                    """).param("role", id).query((rs, n) -> new Member(rs.getObject(1, UUID.class),
                            rs.getString(2), rs.getString(3))).list();
            impacts.add(new RoleImpact(id, role.roleCode(), role.roleName(), members, members.size()));
            members.forEach(member -> visible.put(member.accountId(), member));
        }
        var bindings = jdbc.sql("""
                SELECT ar.role_id,a.id,a.username,a.organization_id,a.enabled,a.deleted,a.updated_at
                FROM freesia.sys_account_role ar JOIN freesia.sys_account a ON a.id=ar.account_id
                WHERE ar.role_id IN (:ids) ORDER BY ar.role_id,a.id
                """).param("ids", ids).query((rs, row) -> new Binding(rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class),
                        rs.getBoolean(5), rs.getBoolean(6), rs.getTimestamp(7).toInstant())).list();
        var records = visible.values().stream().sorted(Comparator.comparing(Member::username).thenComparing(Member::accountId)).toList();
        return new RoleDeletionSnapshot(definitions, bindings, impacts, records, complete);
    }
}
