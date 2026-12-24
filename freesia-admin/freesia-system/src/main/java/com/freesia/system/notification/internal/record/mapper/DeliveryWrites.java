package com.freesia.system.notification.internal.record.mapper;

import com.freesia.system.audit.api.Creator;
import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Only masked target inputs cross this mapper boundary. UUIDs come from the database. */
@Mapper
public interface DeliveryWrites {
    record Mask(String code, String role, String address) {}
    record Fact(String code, String result) {}

    @Select(value = """
            INSERT INTO freesia.mail_message(creator_id,creator_name,purpose,language,acceptance,result,execution_owner)
            VALUES(#{creator.id},#{creator.name},#{purpose},#{language},'NOT_ACCEPTED','NOT_ATTEMPTED',#{owner}) RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    UUID open(String purpose, String language, String owner, Creator creator);

    @Insert("""
            <script>INSERT INTO freesia.mail_target(creator_id,creator_name,message_id,display_code,role,masked_address) VALUES
            <foreach collection="targets" item="t" separator=",">
                (#{creator.id},#{creator.name},#{id},#{t.code},#{t.role},#{t.address})
            </foreach></script>
            """)
    int targets(UUID id, List<Mask> targets, Creator creator);

    @Update("""
            UPDATE freesia.mail_message SET acceptance='ACCEPTED',result=#{result}
            WHERE id=#{id} AND acceptance='NOT_ACCEPTED' AND finished_at IS NULL
            """)
    int admit(UUID id, String result);

    @Select(value = """
            INSERT INTO freesia.mail_attempt(message_id,account_id,account_name,config_version,health_epoch,trial_id,result,
                execution_owner,creator_id,creator_name)
            SELECT id,#{account},#{name},#{version},#{epoch},#{trial},'EXECUTION_UNCONFIRMED',#{owner},creator_id,creator_name
            FROM freesia.mail_message WHERE id=#{id} RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    UUID prepare(UUID id, UUID account, String name, long version, long epoch, UUID trial, String owner);

    @Insert("""
            INSERT INTO freesia.mail_attempt_target(attempt_id,target_id,result,creator_id,creator_name)
            SELECT #{attempt},id,'ACCEPTANCE_UNKNOWN',creator_id,creator_name FROM freesia.mail_target WHERE message_id=#{id}
            """)
    int prepareTargets(UUID id, UUID attempt);

    @Update("UPDATE freesia.mail_target SET result='ACCEPTANCE_UNKNOWN' WHERE message_id=#{id}")
    int uncertainTargets(UUID id);

    @Update("""
            UPDATE freesia.mail_message SET result='EXECUTION_UNCONFIRMED',record_confirmed=false,
              finished_at=NULL,attempt_count=NULL WHERE id=#{id} AND acceptance='ACCEPTED'
            """)
    int uncertain(UUID id);

    @Update("""
            UPDATE freesia.mail_attempt SET result=#{result},safe_reason=#{reason},started_at=#{started},finished_at=#{finished}
            WHERE id=#{attempt} AND execution_owner=#{owner} AND safe_reason IS NULL
            """)
    int finish(UUID attempt, String owner, String result, String reason, Instant started, Instant finished);

    @Update("""
            <script>UPDATE freesia.mail_attempt_target at SET result=v.result FROM freesia.mail_target t,
            (VALUES <foreach collection="facts" item="f" separator=",">(#{f.code},#{f.result})</foreach>) v(code,result)
            WHERE at.attempt_id=#{attempt} AND at.target_id=t.id AND t.message_id=#{id} AND t.display_code=v.code</script>
            """)
    int finishTargets(UUID id, UUID attempt, List<Fact> facts);

    @Update("""
            UPDATE freesia.mail_target t SET result=at.result FROM freesia.mail_attempt_target at
            WHERE at.attempt_id=#{attempt} AND at.target_id=t.id AND t.message_id=#{id}
            """)
    int copyTargets(UUID id, UUID attempt);

    /** No external start: require authoritative absence, or keep the matching prior attempt and its timestamp. */
    @Update("""
            UPDATE freesia.mail_message m SET acceptance=#{acceptance},result=#{result},record_confirmed=true,attempt_count=#{count},
                finished_at=COALESCE(m.finished_at,#{finished}) WHERE m.id=#{id}
                AND ((#{count}=0 AND NOT EXISTS(SELECT 1 FROM freesia.mail_attempt a WHERE a.message_id=m.id))
                  OR (#{count}>0 AND m.acceptance=#{acceptance} AND m.result=#{result} AND m.attempt_count=#{count} AND m.record_confirmed
                      AND (SELECT a.id FROM freesia.mail_attempt a WHERE a.message_id=m.id ORDER BY a.id DESC LIMIT 1)=#{previous}))
            """)
    int finishWithoutNewAttempt(UUID id, UUID previous, String acceptance, String result, int count, Instant finished);

    @Update("""
            UPDATE freesia.mail_message SET acceptance=#{acceptance},result=#{result},attempt_count=#{count},
                record_confirmed=true,finished_at=#{finished} WHERE id=#{id}
            """)
    int summarize(UUID id, String acceptance, String result, int count, Instant finished);
}
