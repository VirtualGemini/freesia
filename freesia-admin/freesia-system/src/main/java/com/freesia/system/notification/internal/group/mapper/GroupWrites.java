package com.freesia.system.notification.internal.group.mapper;

import com.freesia.system.audit.api.Creator;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface GroupWrites {
    @Select(value = """
            INSERT INTO freesia.mail_group(creator_id,creator_name,name,enabled,sort,remark)
            VALUES(#{creator.id},#{creator.name},#{name},#{enabled},#{sort},#{remark}) RETURNING id
            """, affectData = true)
    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    UUID create(String name,boolean enabled,int sort,String remark, Creator creator);
    @Update("UPDATE freesia.mail_group SET name=#{name},enabled=#{enabled},sort=#{sort},remark=#{remark},updated_at=now() WHERE id=#{id} AND NOT deleted")
    int edit(UUID id,String name,boolean enabled,int sort,String remark);
    @Update("UPDATE freesia.mail_group SET enabled=#{enabled},updated_at=now() WHERE id=#{id} AND NOT deleted")
    int enable(UUID id, boolean enabled);
    @Update("UPDATE freesia.mail_group SET deleted=true,updated_at=now() WHERE id=#{id} AND NOT deleted") int delete(UUID id);
    @Update("""
            WITH changed AS (UPDATE freesia.mail_account SET config_version=config_version+1 WHERE group_id=#{id} AND NOT deleted
                RETURNING id,config_version)
            UPDATE freesia.mail_health h SET config_version=c.config_version FROM changed c WHERE h.account_id=c.id
            """) int fenceAccounts(UUID id);
}
