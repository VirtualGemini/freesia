package com.freesia.system.iam.internal.verification.mapper;

import com.freesia.system.iam.internal.verification.dto.PolicyChange;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface VerificationWrites {
    @Update("""
            UPDATE freesia.sys_access_control
            SET forgot_password_enabled=#{enabled},
                recovery_generation=recovery_generation + CASE WHEN forgot_password_enabled AND NOT #{enabled} THEN 1 ELSE 0 END
            WHERE scope_key='global'
            """)
    int setRecovery(@Param("enabled") boolean enabled);

    @Update("""
            UPDATE freesia.sys_access_control SET password_login_enabled=#{enabled},
                password_generation=password_generation + CASE WHEN password_login_enabled AND NOT #{enabled} THEN 1 ELSE 0 END
            WHERE scope_key='global'
            """)
    int setPasswordLogin(@Param("enabled") boolean enabled);

    @Update("""
            UPDATE freesia.sys_access_control SET email_login_enabled=#{enabled},
                email_generation=email_generation + CASE WHEN email_login_enabled AND NOT #{enabled} THEN 1 ELSE 0 END
            WHERE scope_key='global'
            """)
    int setEmailLogin(@Param("enabled") boolean enabled);

    @Update("UPDATE freesia.sys_login_ip_policy SET max_requests=#{input.maxRequests},window_seconds=#{input.windowSeconds},version=version+1 WHERE scope_key='global'")
    int updateIp(@Param("input") com.freesia.system.iam.internal.verification.dto.IpPolicyChange input);

    @Update("""
            UPDATE freesia.sys_verification_policy SET max_failures=#{input.maxAttempts},window_seconds=#{input.windowSeconds},
                pause_seconds=#{input.recoverySeconds},version=version+1,
                changes=(SELECT COALESCE(jsonb_agg(entry ORDER BY (entry->>'version')::bigint),'[]'::jsonb)
                    FROM jsonb_array_elements(changes) entry
                    WHERE (entry->>'at')::numeric > extract(epoch from clock_timestamp())-172800)
                    || jsonb_build_array(jsonb_build_object('version',version+1,'at',extract(epoch from clock_timestamp()),
                        'maximum',#{input.maxAttempts},'window',#{input.windowSeconds},'pause',#{input.recoverySeconds}))
                WHERE scene=#{scene}
            """)
    int update(@Param("scene") String scene, @Param("input") PolicyChange input);
}
