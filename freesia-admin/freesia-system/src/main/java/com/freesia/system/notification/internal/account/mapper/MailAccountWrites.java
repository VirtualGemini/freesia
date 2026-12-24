package com.freesia.system.notification.internal.account.mapper;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.notification.internal.account.dto.SenderAccount;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

@Mapper
public interface MailAccountWrites {
    @Insert("""
            INSERT INTO freesia.mail_account(creator_id,creator_name,id,group_id,name,username,secret_cipher,secret_key_version,from_address,
                from_name,reply_to,host,port,tls_mode,priority,enabled,remark)
            VALUES(#{creator.id},#{creator.name},#{a.id},#{a.groupId},#{a.name},#{a.username},#{a.secretCipher},#{a.secretKeyVersion},#{a.fromAddress},
                #{a.fromName},#{a.replyTo},#{a.host},#{a.port},#{a.tlsMode},#{a.priority},#{a.enabled},#{remark})
            """) int create(@Param("a") SenderAccount account, @Param("remark") String remark, @Param("creator") Creator creator);
    @Update("""
            UPDATE freesia.mail_account SET name=#{a.name},group_id=#{a.groupId},username=#{a.username},secret_cipher=#{a.secretCipher},
                secret_key_version=#{a.secretKeyVersion},from_address=#{a.fromAddress},from_name=#{a.fromName},reply_to=#{a.replyTo},
                host=#{a.host},port=#{a.port},tls_mode=#{a.tlsMode},priority=#{a.priority},enabled=#{a.enabled},remark=#{remark},
                updated_at=now(),config_version=config_version + CASE WHEN
                  ROW(group_id,username,secret_cipher,secret_key_version,from_address,from_name,reply_to,lower(host),port,tls_mode,priority,enabled)
                  IS DISTINCT FROM ROW(#{a.groupId},#{a.username},#{a.secretCipher},#{a.secretKeyVersion},#{a.fromAddress},#{a.fromName},
                    #{a.replyTo},lower(#{a.host}),#{a.port},#{a.tlsMode},#{a.priority},#{a.enabled}) THEN 1 ELSE 0 END WHERE id=#{a.id} AND NOT deleted
            """) int change(@Param("a") SenderAccount account, @Param("remark") String remark);
    @Update("UPDATE freesia.mail_account SET enabled=#{enabled},updated_at=now(),config_version=config_version+1 WHERE id=#{id} AND NOT deleted AND enabled<>#{enabled}")
    int enable(UUID id, boolean enabled);
    @Update("UPDATE freesia.mail_account SET deleted=true,updated_at=now(),config_version=config_version+1 WHERE id=#{id} AND NOT deleted")
    int delete(UUID id);
    @Insert("""
            INSERT INTO freesia.mail_health(account_id,config_version,creator_id,creator_name)
            SELECT id,config_version,creator_id,creator_name FROM freesia.mail_account WHERE id=#{id}
            ON CONFLICT(account_id) DO UPDATE SET config_version=excluded.config_version
            """) int fence(UUID id);
}
