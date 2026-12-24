package com.freesia.system.file.internal.metadata.mapper;

import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface FileWrites {
    @Update("""
            UPDATE freesia.sys_file_object SET state='READY',size_bytes=#{size},content_type=#{type},updated_at=now()
            WHERE id=#{id} AND state='WRITING' AND purpose IN ('FILE','AVATAR')
            """)
    int ready(UUID id, long size, String type);

    @Insert("""
            INSERT INTO freesia.sys_file(id,object_id,name,uploader_id,organization_id,creator_id,creator_name)
            SELECT #{id},id,#{name},#{uploader},#{organization},creator_id,creator_name
            FROM freesia.sys_file_object WHERE id=#{object}
            """)
    int register(UUID id, UUID object, String name, UUID uploader, UUID organization);

    @Insert("""
            INSERT INTO freesia.sys_file_direct(object_id,uploader_id,name,expected_size,expires_at,creator_id,creator_name)
            SELECT id,#{actor},#{name},#{size},#{expires},creator_id,creator_name
            FROM freesia.sys_file_object WHERE id=#{object}
            """)
    int reserve(UUID object, UUID actor, String name, long size, java.time.Instant expires);

    @Update("""
            UPDATE freesia.sys_file_direct SET file_id=#{file}
            WHERE object_id=#{object} AND uploader_id=#{actor} AND file_id IS NULL AND expires_at>clock_timestamp()
            """)
    int complete(UUID object, UUID actor, UUID file);

    @Update("UPDATE freesia.sys_file SET visibility=#{visibility} WHERE id=#{id} AND deleted_at IS NULL")
    int visibility(UUID id, String visibility);

    @Update("UPDATE freesia.sys_file SET deleted_at=now(),visibility='private' WHERE id=#{id} AND deleted_at IS NULL")
    int deleted(UUID id);
}
