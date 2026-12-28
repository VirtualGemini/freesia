package com.freesia.system.file.internal.metadata.mapper;

import com.freesia.system.audit.api.Creator;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface PublicImageWrites {
    @Select(value = """
            INSERT INTO freesia.sys_brand_image(slot,content,creator_id,creator_name)
            VALUES(#{slot},#{png},#{creator.id},#{creator.name})
            ON CONFLICT(slot) DO UPDATE SET id=excluded.id,content=excluded.content,
                created_at=excluded.created_at,creator_id=excluded.creator_id,creator_name=excluded.creator_name
            RETURNING id
            """, affectData = true)
    UUID replace(String slot, byte[] png, Creator creator);

    @Delete("DELETE FROM freesia.sys_brand_image WHERE slot=#{slot}")
    void clear(String slot);
}
