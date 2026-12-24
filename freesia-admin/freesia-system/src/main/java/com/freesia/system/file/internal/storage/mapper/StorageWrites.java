package com.freesia.system.file.internal.storage.mapper;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.file.internal.storage.dto.Location;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface StorageWrites {
    @Insert("""
            INSERT INTO freesia.sys_file_config(creator_id,creator_name,id,name,storage,remark)
            VALUES(#{creator.id},#{creator.name},#{id},#{name},#{storage},#{remark})
            """)
    int create(UUID id, String name, int storage, String remark, Creator creator);

    @Insert("""
            INSERT INTO freesia.sys_file_access(creator_id,creator_name,config_id,authority,key_version,secret_cipher,host_key)
            VALUES(#{creator.id},#{creator.name},#{id},#{authority},#{access.version},#{access.cipher},#{access.hostKey})
            ON CONFLICT(config_id,authority) DO UPDATE SET key_version=excluded.key_version,
                secret_cipher=excluded.secret_cipher,host_key=excluded.host_key
            """)
    int access(UUID id, String authority, Location.Access access, Creator creator);

    @Insert("""
            INSERT INTO freesia.sys_file_config_revision(creator_id,creator_name,config_id,revision,base_path,authority,endpoint,port,
                ftp_mode,bucket,region,path_style)
            SELECT #{creator.id},#{creator.name},id,revision,#{target.basePath},#{authority},#{target.endpoint},#{target.port},#{target.mode},
                #{target.bucket},#{target.region},#{target.pathStyle}
            FROM freesia.sys_file_config WHERE id=#{id} AND NOT deleted
            """)
    int revision(UUID id, String authority, Location.Target target, Creator creator);

    @Update("""
            UPDATE freesia.sys_file_config SET name=#{name},updated_at=now(),
                remark=CASE WHEN #{hasRemark} THEN #{remark,jdbcType=VARCHAR} ELSE remark END,
                revision=revision+CASE WHEN #{moved} THEN 1 ELSE 0 END WHERE id=#{id} AND NOT deleted
            """)
    int edit(UUID id, String name, boolean hasRemark, String remark, boolean moved);

    @Update("UPDATE freesia.sys_file_config SET is_default=false,updated_at=now() WHERE is_default")
    void clearDefault();

    @Update("UPDATE freesia.sys_file_config SET is_default=true,updated_at=now() WHERE id=#{id} AND enabled AND NOT deleted")
    int setDefault(UUID id);

    @Update("""
            UPDATE freesia.sys_file_config SET enabled=#{enabled},is_default=is_default AND #{enabled},updated_at=now()
            WHERE id=#{id} AND NOT deleted
            """)
    int enable(UUID id, boolean enabled);

    @Update("""
            UPDATE freesia.sys_file_config c SET deleted=true,enabled=false,updated_at=now()
            WHERE c.id=#{id} AND NOT c.deleted AND NOT c.is_default AND NOT EXISTS (
              SELECT 1 FROM freesia.sys_file_config_revision r JOIN freesia.sys_file_object o ON o.revision_id=r.id
              WHERE r.config_id=c.id AND o.state<>'DELETED')
            """)
    int delete(UUID id);

    @Insert("""
            INSERT INTO freesia.sys_file_object(creator_id,creator_name,id,revision_id,purpose,state)
            VALUES(#{creator.id},#{creator.name},#{id},#{revision},#{purpose},'WRITING')
            """)
    int start(UUID id, UUID revision, String purpose, Creator creator);

    @Update("""
            UPDATE freesia.sys_file_object SET state='READY',size_bytes=#{size},content_type='application/zip',updated_at=now()
            WHERE id=#{id} AND state='WRITING' AND purpose='ARCHIVE'
            """)
    int registerArchive(UUID id, long size);

    @Update("UPDATE freesia.sys_file_object SET state=#{state},updated_at=now() WHERE id=#{id} AND state=#{previous}")
    int transition(UUID id, String previous, String state);
}
