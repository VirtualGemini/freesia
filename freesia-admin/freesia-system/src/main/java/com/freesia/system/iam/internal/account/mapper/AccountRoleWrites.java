package com.freesia.system.iam.internal.account.mapper;

import com.freesia.system.audit.api.Creator;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface AccountRoleWrites {
    @Insert("""
            INSERT INTO freesia.sys_account_role(creator_id,creator_name,account_id,role_id)
            VALUES(#{creator.id},#{creator.name},#{account},#{role}) ON CONFLICT DO NOTHING
            """)
    int bind(@Param("account") UUID account, @Param("role") UUID role, @Param("creator") Creator creator);
    @Delete("DELETE FROM freesia.sys_account_role WHERE account_id=#{account} AND role_id=#{role}")
    int unbind(@Param("account") UUID account, @Param("role") UUID role);
}
