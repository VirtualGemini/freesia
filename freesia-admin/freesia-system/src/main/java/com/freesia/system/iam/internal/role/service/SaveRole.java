package com.freesia.system.iam.internal.role.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.error.ApiException;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.role.dto.RoleInput;
import com.freesia.system.iam.internal.role.dto.RolePermissionsInput;
import com.freesia.system.iam.internal.role.entity.RoleRow;
import com.freesia.system.iam.internal.role.mapper.RoleWrites;
import com.freesia.system.iam.internal.role.query.RoleManagementQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class SaveRole {
    private final JdbcClient jdbc;
    private final RoleWrites writes;
    private final RoleManagementQueries roles;
    private final AuthorizationQueries authorization;
    private final ManagementActions actions;
    public SaveRole(JdbcClient jdbc, RoleWrites writes, RoleManagementQueries roles, AuthorizationQueries authorization, ManagementActions actions) {
        this.jdbc = jdbc; this.writes = writes; this.roles = roles; this.authorization = authorization; this.actions = actions;
    }
    public UUID save(UUID actor, UUID id, RoleInput input, String trace) {
        String action = id == null ? "system:role:create" : "system:role:update";
        return actions.run(actor, action, "role", id == null ? null : id.toString(), trace, () -> {
            if (input.roleCode() == null || !input.roleCode().matches("[A-Za-z0-9_.:-]{1,80}")
                    || input.roleName() == null || input.roleName().isBlank() || input.roleName().length() > 100
                    || input.roleCode().equals("R_SUPER") || input.description() != null && input.description().length() > 500) {
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
            }
            if (id != null) {
                var original = roles.forWrite(id);
                if (original.enabled() != input.enabled()) authorization.require(actor, "system:role:status");
                ManagementActions.uniqueField(IamErrorCode.ROLE_CODE_TAKEN, () -> writes.changeDetails(id, input));
                return id;
            }
            var row = new RoleRow();
            row.createdBy(Creator.current());
            row.setRoleCode(input.roleCode());
            row.setRoleName(input.roleName().trim());
            row.setDescription(input.description() == null ? "" : input.description());
            row.setEnabled(input.enabled());
            row.setDataScope("SELF");
            ManagementActions.uniqueField(IamErrorCode.ROLE_CODE_TAKEN, () -> writes.insertSelective(row));
            return row.getId();
        });
    }
    public UUID permissions(UUID actor, UUID id, RolePermissionsInput input, String trace) {
        return actions.run(actor, "system:role:permission", "role", id.toString(), trace, () -> {
            roles.forWrite(id);
            if (input.menuIds() == null || input.customOrganizationIds() == null
                    || input.dataScope() == null || input.menuIds().contains(null)
                    || input.customOrganizationIds().contains(null)) {
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
            }
            var menus = new HashSet<>(input.menuIds());
            var organizations = new HashSet<>(input.customOrganizationIds());
            if (!Set.of("SELF", "ALL", "CUSTOM_ORGS", "ORG", "SUB_ORG", "ORG_AND_SUB").contains(input.dataScope())
                    || !menus.isEmpty() && jdbc.sql("SELECT count(*) FROM freesia.sys_menu WHERE NOT deleted AND id IN (:ids)")
                        .param("ids", menus).query(Integer.class).single() != menus.size()
                    || "CUSTOM_ORGS".equals(input.dataScope()) && (organizations.isEmpty()
                        || jdbc.sql("SELECT count(*) FROM freesia.sys_organization WHERE id IN (:ids)")
                        .param("ids", organizations).query(Integer.class).single() != organizations.size())) {
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
            }
            writes.changeScope(id, input.dataScope());
            writes.clearUse(id);
            writes.clearOrganizations(id);
            var creator = Creator.current();
            for (UUID menu : menus) writes.addUse(id, menu, creator);
            if ("CUSTOM_ORGS".equals(input.dataScope())) for (UUID org : organizations) writes.addOrganization(id, org, creator);
            return id;
        });
    }
    public boolean status(UUID actor,UUID id,boolean enabled,String trace) {
        return actions.run(actor,"system:role:status","role",id.toString(),trace,()->{
            roles.forWrite(id);
            return writes.changeStatus(id,enabled)==1;
        });
    }
}
