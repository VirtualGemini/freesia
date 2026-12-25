package com.freesia.system.audit.internal.login.mapper;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.audit.LoginAudit;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import com.freesia.system.audit.api.AuditAuthority.Subject;

@Mapper
public interface LoginAuditWrites {
    @Insert("""
            INSERT INTO freesia.sys_login_log(creator_id,creator_name,account_id,username,organization_id,session_id,
                event_type,login_method,stage,result,outcome_code,
                client_ip,trace_id,user_agent,country_name,province_name,city_name,isp,country_code,event_time)
            VALUES(#{creator.id},#{creator.name},#{event.accountId},#{subject.username},#{subject.organizationId},#{event.sessionId},
                #{event.eventType},#{event.loginMethod},#{event.stage},#{event.success}::boolean::int,#{event.outcomeCode},
                #{event.origin.clientIp}::inet,#{event.origin.traceId},#{event.origin.userAgent},#{event.origin.location.countryName},
                #{event.origin.location.provinceName},#{event.origin.location.cityName},#{event.origin.location.isp},#{event.origin.location.countryCode},#{event.occurredAt})
            ON CONFLICT (session_id) WHERE event_type='LOGOUT' AND session_id IS NOT NULL DO NOTHING
            """)
    int insertLogin(@Param("event") LoginAudit event, @Param("subject") Subject subject, @Param("creator") Creator creator);
}
