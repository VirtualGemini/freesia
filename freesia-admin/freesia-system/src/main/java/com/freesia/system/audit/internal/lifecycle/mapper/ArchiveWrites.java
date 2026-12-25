package com.freesia.system.audit.internal.lifecycle.mapper;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.*;
import com.freesia.system.audit.internal.management.dto.LogKind;
import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Mapper
public interface ArchiveWrites {
    @Update("UPDATE freesia.sys_log_policy SET retention_days=#{days} WHERE scope_key='global'")
    int retention(int days);
    @Update("UPDATE freesia.sys_log_policy SET cleanup_enabled=#{enabled},cleanup_days=#{days} WHERE scope_key='global'")
    int cleanup(boolean enabled, int days);
    @Update("UPDATE freesia.sys_log_policy SET config_id=#{config},auto_archive=#{required} WHERE scope_key='global'")
    int destination(UUID config, boolean required);
    @Update("UPDATE freesia.sys_log_policy SET last_run=#{date} WHERE scope_key='global'")
    int completed(LocalDate date);

    @Insert("""
            INSERT INTO freesia.sys_log_archive(id,kind,start_at,end_at,config_id,config_name,actor_id,username,expected,creator_id,creator_name)
            VALUES(#{id},#{kind},#{window.start},#{window.end},#{config},#{name},#{creator.id},
                CASE WHEN #{creator.id}::uuid IS NULL THEN NULL ELSE #{creator.name} END,#{count},#{creator.id},#{creator.name})
            """)
    int enqueue(UUID id, String kind, Window window, UUID config, String name, Creator creator, long count);
    @Update("""
            UPDATE freesia.sys_log_archive SET state='RUNNING',started_at=now(),lease=#{lease},lease_until=now()+interval '15 minutes'
            WHERE id=#{id} AND (state='QUEUED' OR (state='RUNNING' AND lease_until<now()))
            """)
    int claim(UUID id, UUID lease);
    @Update("""
            UPDATE freesia.sys_log_archive SET state='QUEUED',failure=NULL,finished_at=NULL,
                retry_at=now(),retry_count=retry_count+1,retry_actor=#{actor},
                config_id=#{config},config_name=#{name} WHERE id=#{id} AND state='FAILED'
            """)
    int retry(UUID id, UUID config, String name, UUID actor);
    @Update("""
            UPDATE freesia.sys_log_archive SET state=#{state},failure=#{failure},finished_at=now(),lease=NULL,lease_until=NULL
            WHERE id=#{id} AND lease=#{lease} AND state='RUNNING'
            """)
    int finish(UUID id, UUID lease, String state, String failure);
    @Update("""
            UPDATE freesia.sys_log_archive SET processed=processed+#{count},size_bytes=size_bytes+#{bytes},
                lease_until=now()+interval '15 minutes' WHERE id=#{id} AND lease=#{lease} AND state='RUNNING'
            """)
    int advance(UUID id, UUID lease, int count, int bytes);
    @Insert("""
            INSERT INTO freesia.sys_log_volume(object_id,archive_id,part,records,size_bytes,sha256,creator_id,creator_name)
            VALUES(#{volume.objectId},#{volume.archiveId},#{volume.part},#{volume.records},#{volume.sizeBytes},
                #{volume.sha256},#{creator.id},#{creator.name})
            """)
    int register(ArchiveVolume volume, Creator creator);
    @Insert("""
            <script>INSERT INTO freesia.sys_log_coverage(creator_id,creator_name,kind,log_id,object_id) VALUES
            <foreach collection="ids" item="id" separator=",">(#{creator.id},#{creator.name},#{kind},#{id},#{object})</foreach></script>
            """)
    int cover(String kind, UUID object, List<UUID> ids, Creator creator);
    @Update("UPDATE freesia.sys_log_volume SET valid=false WHERE object_id=#{object} AND valid")
    int invalidate(UUID object);
    @Update("""
            UPDATE freesia.sys_log_archive SET state='FAILED',failure='CORRUPT',finished_at=now(),
                processed=processed-#{records},size_bytes=size_bytes-#{sizeBytes} WHERE id=#{archiveId}
            """)
    int damaged(ArchiveVolume volume);
    @Delete("DELETE FROM freesia.sys_log_coverage WHERE object_id=#{object}")
    int uncover(UUID object);
    @Delete("""
            <script>DELETE FROM freesia.sys_log_coverage WHERE kind=#{kind} AND log_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach></script>
            """)
    int forget(String kind, List<UUID> ids);

    @DeleteProvider(type=Sql.class, method="expired")
    int expire(@Param("kind") LogKind kind, @Param("ids") List<UUID> ids, @Param("end") Instant end);
    final class Sql {
        public static String expired(@Param("kind") LogKind kind) {
            return "<script>DELETE FROM " + kind.table + " l USING freesia.sys_log_policy p " + """
                    WHERE p.scope_key='global' AND p.cleanup_enabled AND p.cleanup_days>p.retention_days
                      AND p.retention_days>=180 AND l.created_at &lt; #{end}
                      AND l.created_at &lt; now()-p.cleanup_days*interval '24 hours'
                      AND (NOT p.auto_archive OR EXISTS (
                          SELECT FROM freesia.sys_log_coverage c JOIN freesia.sys_log_volume v ON c.object_id=v.object_id
                          JOIN freesia.sys_log_archive a ON a.id=v.archive_id
                          WHERE c.kind=#{kind.key} AND c.log_id=l.id AND v.valid AND a.state='DONE'))
                      AND l.id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>
                    </script>""";
        }
    }
}
