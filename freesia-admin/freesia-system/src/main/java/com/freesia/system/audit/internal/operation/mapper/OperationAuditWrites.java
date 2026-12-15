package com.freesia.system.audit.internal.operation.mapper;

import com.freesia.common.audit.OperationAudit;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import com.freesia.system.audit.api.AuditAuthority.Subject;
import com.freesia.common.audit.ClientOrigin;

@Mapper
public interface OperationAuditWrites {
    @Insert("""
            INSERT INTO freesia.sys_operation_log(actor_id,action,target_type,target_id,result,outcome_code,trace_id,occurred_at,
                correlation_id,source_ip,username,organization_id,session_id,user_agent,country_name,province_name,city_name,isp,country_code,cost_time_ms)
            VALUES(#{event.actorId},#{event.action},#{event.targetType},#{event.targetId},#{event.success}::boolean::int,#{event.outcomeCode},#{event.traceId},#{event.occurredAt},#{event.correlationId},
                COALESCE(#{event.sourceIp},#{origin.clientIp}),#{subject.username},#{subject.organizationId},#{subject.sessionId},
                #{origin.userAgent},#{origin.location.countryName},#{origin.location.provinceName},#{origin.location.cityName},
                #{origin.location.isp},#{origin.location.countryCode},#{elapsed})
            ON CONFLICT (correlation_id,action) WHERE correlation_id IS NOT NULL DO NOTHING
            """)
    int insertOperation(@Param("event") OperationAudit event, @Param("subject") Subject subject,
                        @Param("origin") ClientOrigin origin, @Param("elapsed") Long elapsed);
}
