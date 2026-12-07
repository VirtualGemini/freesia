package com.freesia.system.notification.internal.record.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;
import java.util.UUID;

/** Solely records the proved end of execution. Never manufactures a protocol reply or an attempt start. */
@Mapper
public interface ExitedOwnerWrites {
    @Update("""
            UPDATE freesia.mail_message m SET result='INTERRUPTED',finished_at=clock_timestamp(),record_confirmed=true
            WHERE id=#{message} AND execution_owner=#{owner} AND acceptance='ACCEPTED' AND finished_at IS NULL
              AND result IN ('QUEUED','NOT_ATTEMPTED') AND attempt_count=0
              AND NOT EXISTS(SELECT 1 FROM freesia.mail_attempt a WHERE a.message_id=m.id)
            """)
    int neverPrepared(UUID message, String owner);

    @Update("""
            UPDATE freesia.mail_attempt SET finished_at=clock_timestamp(),
                safe_reason=CASE WHEN result='EXECUTION_UNCONFIRMED' AND safe_reason IS NULL THEN 'TRANSPORT_UNKNOWN' ELSE safe_reason END,
                result=CASE WHEN result='EXECUTION_UNCONFIRMED' AND safe_reason IS NULL THEN 'INTERRUPTED' ELSE result END
            WHERE id=#{attempt} AND message_id=#{message} AND execution_owner=#{owner} AND finished_at IS NULL
            """)
    int endAttempt(UUID message, UUID attempt, String owner);

    @Update("""
            UPDATE freesia.mail_message m SET finished_at=a.finished_at,record_confirmed=true,
                result=CASE WHEN m.result='EXECUTION_UNCONFIRMED' THEN 'INTERRUPTED' ELSE m.result END
            FROM freesia.mail_attempt a WHERE m.id=#{message} AND m.execution_owner=#{owner} AND m.acceptance='ACCEPTED'
                AND m.finished_at IS NULL AND a.message_id=m.id AND a.id=#{attempt} AND a.execution_owner=m.execution_owner
                AND a.finished_at IS NOT NULL AND NOT EXISTS (SELECT 1 FROM freesia.mail_attempt newer WHERE newer.message_id=m.id AND newer.id>a.id)
            """)
    int endMessage(UUID message, UUID attempt, String owner);

    @Update("""
            UPDATE freesia.mail_health h SET trial_id=NULL,trial_owner=NULL,trial_started_at=NULL,
                avoid_until=CASE WHEN h.config_version=a.config_version AND c.config_version=a.config_version
                    THEN clock_timestamp()+interval '5 minutes' ELSE h.avoid_until END,
                epoch=h.epoch+CASE WHEN h.config_version=a.config_version AND c.config_version=a.config_version THEN 1 ELSE 0 END
            FROM freesia.mail_attempt a JOIN freesia.mail_account c ON c.id=a.account_id
            WHERE a.id=#{attempt} AND a.message_id=#{message} AND a.execution_owner=#{owner} AND a.finished_at IS NOT NULL
                AND h.account_id=a.account_id AND h.trial_id=a.trial_id AND h.trial_owner=a.execution_owner
                AND h.epoch=a.health_epoch AND h.config_version=c.config_version AND c.config_version>=a.config_version
            """)
    int endOriginalTrial(UUID message, UUID attempt, String owner);
}
