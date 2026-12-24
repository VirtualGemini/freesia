package com.freesia.system.iam.internal.role.mapper;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.iam.internal.role.entity.RoleRow;
import com.freesia.system.iam.internal.role.dto.RoleInput;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface RoleWrites extends BaseMapper<RoleRow> {
    @Update("""
            UPDATE freesia.sys_role SET role_code=#{input.roleCode},role_name=#{input.roleName},
            description=COALESCE(#{input.description},''),enabled=#{input.enabled},updated_at=now() WHERE id=#{id}
            """)
    int changeDetails(@Param("id") UUID id, @Param("input") RoleInput input);
    @Update("UPDATE freesia.sys_role SET data_scope=#{scope},updated_at=now() WHERE id=#{id}")
    int changeScope(@Param("id") UUID id, @Param("scope") String scope);
    @Delete("DELETE FROM freesia.sys_role_menu_permission WHERE role_id=#{id}")
    int clearUse(UUID id);
    @Delete("DELETE FROM freesia.sys_role_scope_organization WHERE role_id=#{id}")
    int clearOrganizations(UUID id);
    @Insert("""
            INSERT INTO freesia.sys_role_menu_permission(creator_id,creator_name,role_id,menu_id)
            VALUES(#{creator.id},#{creator.name},#{role},#{menu})
            """)
    int addUse(@Param("role") UUID role, @Param("menu") UUID menu, @Param("creator") Creator creator);
    @Insert("""
            INSERT INTO freesia.sys_role_scope_organization(creator_id,creator_name,role_id,organization_id)
            VALUES(#{creator.id},#{creator.name},#{role},#{organization})
            """)
    int addOrganization(@Param("role") UUID role, @Param("organization") UUID organization, @Param("creator") Creator creator);
    @Update("UPDATE freesia.sys_role SET enabled=#{enabled},updated_at=now() WHERE id=#{id}")
    int changeStatus(@Param("id")UUID id,@Param("enabled")boolean enabled);
    @Delete("DELETE FROM freesia.sys_account_role WHERE role_id=#{id}")
    int clearMembers(UUID id);
    @Update("UPDATE freesia.sys_role SET deleted=true,enabled=false,updated_at=now() WHERE id=#{id} AND NOT deleted AND NOT built_in")
    int markDeleted(UUID id);
}
