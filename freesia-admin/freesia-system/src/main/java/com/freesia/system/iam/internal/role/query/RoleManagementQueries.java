package com.freesia.system.iam.internal.role.query;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.menu.query.MenuTitles;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.role.dto.RoleDetail;
import com.freesia.system.iam.internal.role.dto.PermissionOption;
import com.freesia.system.iam.internal.authorization.query.PermissionQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class RoleManagementQueries {
    private final JdbcClient jdbc;
    private final AuthorizationQueries authorization;
    public RoleManagementQueries(JdbcClient jdbc, AuthorizationQueries authorization) {
        this.jdbc = jdbc; this.authorization = authorization;
    }

    public RoleDetail detail(UUID id) {
        return jdbc.sql("SELECT * FROM freesia.sys_role WHERE id=:id AND NOT deleted").param("id", id)
                .query((rs, row) -> new RoleDetail(id, rs.getString("role_code"), rs.getString("role_name"),
                        rs.getString("description"), rs.getBoolean("enabled"), rs.getBoolean("built_in") ? 0 : 1,
                        rs.getString("data_scope"), authorization.custom(id), uses(id),
                        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()))
                .optional().orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND));
    }
    private List<UUID> uses(UUID id) {
        return jdbc.sql("SELECT menu_id FROM freesia.sys_role_menu_permission WHERE role_id=:id ORDER BY menu_id")
                .param("id", id).query(UUID.class).list();
    }
    public RoleDetail forWrite(UUID id) {
        var role = detail(id);
        if (role.type() == 0) throw new ApiException(CommonErrorCode.FORBIDDEN);
        return role;
    }

    public List<RoleDetail> list(String name, String code) {
        return jdbc.sql("""
                SELECT id FROM freesia.sys_role WHERE NOT deleted
                AND (:name='' OR role_name ILIKE :namePattern) AND (:code='' OR role_code ILIKE :codePattern) ORDER BY created_at DESC,id DESC
                """).param("name", name).param("namePattern", "%"+name+"%").param("code", code).param("codePattern", "%"+code+"%")
                .query(UUID.class).list().stream().map(this::detail).toList();
    }

    public List<PermissionOption> options() {
        return jdbc.sql(PermissionQueries.ACTIVE_NODES + """
                SELECT action.id,coalesce(action.parent_id,(
                    SELECT menu.id FROM freesia.sys_menu menu
                    WHERE action.menu_type='button' AND menu.menu_type='menu'
                    AND lower(menu.name)=split_part(action.auth_mark,':',2)
                    AND menu.enabled AND NOT menu.deleted ORDER BY menu.sort,menu.id LIMIT 1
                )) parent_id,action.name,action.title,action.auth_mark,action.menu_type,
                  action.title_i18n->>'zh' title_zh,action.title_i18n->>'en' title_en
                FROM freesia.sys_menu action JOIN active_nodes active ON active.id=action.id ORDER BY action.sort,action.id
                """)
                .query((rs, row) -> new PermissionOption(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
                        rs.getString("name"), rs.getString("title"), MenuTitles.read(rs),
                        rs.getString("auth_mark"), rs.getString("menu_type")))
                .list();
    }
}
