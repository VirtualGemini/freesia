package com.freesia.system.iam.internal.password.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.UUID;

@Mapper
public interface PasswordWrites {
    @Update("""
            UPDATE freesia.sys_account SET password_hash=#{replacement}, updated_at=now()
            WHERE id=#{id} AND password_hash=#{expected} AND enabled AND NOT deleted
            """)
    int upgradePassword(@Param("id") UUID id, @Param("expected") String expected, @Param("replacement") String replacement);

    @Update("""
            UPDATE freesia.sys_account SET password_hash=#{hash},password_changed_at=now(),must_change_password=false,
            session_version=session_version+1,updated_at=now()
            WHERE id=#{id} AND enabled AND NOT deleted
            """)
    int resetPassword(@Param("id") UUID id, @Param("hash") String hash);
}
