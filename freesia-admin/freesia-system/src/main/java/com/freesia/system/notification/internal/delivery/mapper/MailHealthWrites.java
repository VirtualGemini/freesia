package com.freesia.system.notification.internal.delivery.mapper;

import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface MailHealthWrites {
    /** Claim and read the generation in one write. No lock or tentative trial is left on rejected candidates. */
    @Select(value = """
            UPDATE freesia.mail_health SET trial_id=#{trial},trial_owner=#{owner},trial_started_at=clock_timestamp()
            WHERE account_id=#{account} AND config_version=#{version} AND trial_id IS NULL
                AND avoid_until IS NOT NULL AND avoid_until<=clock_timestamp() RETURNING epoch
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long claim(UUID account, long version, UUID trial, String owner);

    @Update("""
            UPDATE freesia.mail_health h SET fail_count=CASE WHEN #{accepted} THEN 0 ELSE h.fail_count+1 END,
                avoid_until=CASE WHEN NOT #{accepted} AND h.fail_count>=2 THEN clock_timestamp()+interval '5 minutes' END,
                epoch=h.epoch+CASE WHEN NOT #{accepted} AND h.fail_count>=2 THEN 1 ELSE 0 END
            FROM freesia.mail_account a WHERE h.account_id=#{account} AND a.id=h.account_id AND NOT a.deleted
              AND a.config_version=#{version} AND h.config_version=#{version} AND h.epoch=#{epoch}
              AND h.avoid_until IS NULL AND h.trial_id IS NULL
            """)
    int normal(UUID account, long version, long epoch, boolean accepted);

    /** Only the actual owner ending this exact attempt can release its claim, even after reconfiguration. */
    @Update("""
            UPDATE freesia.mail_health h SET trial_id=NULL,trial_owner=NULL,trial_started_at=NULL,
                fail_count=CASE WHEN h.config_version=#{version} AND a.config_version=#{version} AND h.epoch=#{epoch}
                    AND #{action}='HEAL' THEN 0 ELSE h.fail_count END,
                avoid_until=CASE WHEN h.config_version<>#{version} OR a.config_version<>#{version} OR h.epoch<>#{epoch} THEN h.avoid_until
                    WHEN #{action}='HEAL' THEN NULL WHEN #{action}='AVOID' THEN clock_timestamp()+interval '5 minutes'
                    ELSE h.avoid_until END,
                epoch=h.epoch+1
            FROM freesia.mail_account a WHERE h.account_id=#{account} AND a.id=h.account_id
                AND h.trial_id=#{trial} AND h.trial_owner=#{owner}
            """)
    int endTrial(UUID account, long version, long epoch, UUID trial, String owner, String action);
}
