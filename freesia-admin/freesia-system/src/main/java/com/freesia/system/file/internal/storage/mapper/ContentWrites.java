package com.freesia.system.file.internal.storage.mapper;

import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface ContentWrites {
    @Select(value = """
            INSERT INTO freesia.sys_file_content(object_id,chunk_no,content,creator_id,creator_name)
            SELECT id,#{number},#{content},creator_id,creator_name FROM freesia.sys_file_object WHERE id=#{id}
            RETURNING object_id=#{id} AND chunk_no=#{number} AND sha256(content)=#{digest}
            """, affectData = true)
    Boolean append(UUID id, int number, byte[] content, byte[] digest);

    @Delete("DELETE FROM freesia.sys_file_content WHERE object_id=#{id}")
    void delete(UUID id);
}
