package com.freesia.system.iam.internal.security.mapper;

import com.freesia.system.audit.api.Creator;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface SecurityWrites {
    @Insert("""
            INSERT INTO freesia.sys_account_security(creator_id,creator_name,account_id)
            VALUES(#{creator.id},#{creator.name},#{id}) ON CONFLICT DO NOTHING
            """)
    int ensure(UUID id, Creator creator);

    @Update("""
            UPDATE freesia.sys_account_security SET binding_id=uuidv7(),totp_cipher=#{cipher},
              key_version=#{keyVersion},security_version=security_version+1 WHERE account_id=#{id}
            """)
    int bindTotp(@Param("id") UUID id, @Param("cipher") String cipher, @Param("keyVersion") String keyVersion);
    @Update("""
            UPDATE freesia.sys_account_security SET binding_id=NULL,totp_cipher=NULL,key_version=NULL,
            security_version=security_version+1 WHERE account_id=#{id}
            """)
    int clearTotp(UUID id);
    @Update("UPDATE freesia.sys_account_security SET security_version=security_version+1 WHERE account_id=#{id}")
    int advance(UUID id);
    @Update("UPDATE freesia.sys_account SET session_version=session_version+1,updated_at=now() WHERE id=#{id}")
    int revokeGeneration(UUID id);
    @Insert("""
            INSERT INTO freesia.sys_totp_used_step(creator_id,creator_name,binding_id,time_step) VALUES(#{creator.id},#{creator.name},#{binding},#{step})
            ON CONFLICT DO NOTHING
            """)
    int consumeStep(@Param("binding") UUID binding, @Param("step") long step, @Param("creator") Creator creator);
    @Delete("DELETE FROM freesia.sys_totp_recovery_code WHERE account_id=#{id}")
    int clearRecovery(UUID id);
    @Insert("""
            INSERT INTO freesia.sys_totp_recovery_code(creator_id,creator_name,account_id,binding_id,code_digest)
            VALUES(#{creator.id},#{creator.name},#{account},#{binding},#{digest})
            """)
    int addRecovery(@Param("account") UUID account, @Param("binding") UUID binding, @Param("digest") String digest, @Param("creator") Creator creator);
    @Update("""
            UPDATE freesia.sys_totp_recovery_code SET used_at=now()
            WHERE binding_id=#{binding} AND code_digest=#{digest} AND used_at IS NULL
            """)
    int consumeRecovery(@Param("binding") UUID binding, @Param("digest") String digest);
    @Update("""
            UPDATE freesia.sys_account_security SET security_email=#{email},email_verified_at=NULL,
            email_login_verified_at=NULL,email_mfa=false,security_version=security_version+1 WHERE account_id=#{id}
            """)
    int setPendingEmail(@Param("id") UUID id, @Param("email") String email);
    @Update("""
            UPDATE freesia.sys_account_security SET security_email=#{email},email_verified_at=now(),
            email_login_verified_at=now(),security_version=security_version+1 WHERE account_id=#{id}
            """)
    int bindEmail(@Param("id") UUID id, @Param("email") String email);
    @Update("""
            UPDATE freesia.sys_account_security SET email_verified_at=now(),email_login_verified_at=now(),
            security_version=security_version+1 WHERE account_id=#{id}
            """)
    int qualifyEmail(UUID id);
    @Update("""
            UPDATE freesia.sys_account_security SET email_mfa=#{enabled},security_version=security_version+1
            WHERE account_id=#{id}
            """)
    int emailFactor(@Param("id") UUID id, @Param("enabled") boolean enabled);
    @Insert("""
            INSERT INTO freesia.sys_security_recovery_audit(creator_id,creator_name,actor_id,target_id,action,reason,identity_verified)
            VALUES(#{creator.id},#{creator.name},#{actor},#{target},#{action},#{reason},true)
            """)
    int recoveryAudit(@Param("actor") UUID actor, @Param("target") UUID target,
                      @Param("action") String action, @Param("reason") String reason, @Param("creator") Creator creator);
    @Update("""
            UPDATE freesia.sys_account_security SET totp_cipher=#{cipher},key_version=#{newVersion}
            WHERE account_id=#{account} AND binding_id=#{binding} AND key_version=#{oldVersion}
            """)
    int rotateKey(@Param("account") UUID account, @Param("binding") UUID binding,
                  @Param("oldVersion") String oldVersion, @Param("newVersion") String newVersion,
                  @Param("cipher") String cipher);
}
