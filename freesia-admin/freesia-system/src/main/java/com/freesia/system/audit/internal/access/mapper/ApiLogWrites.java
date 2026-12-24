package com.freesia.system.audit.internal.access.mapper;

import com.freesia.system.audit.internal.access.dto.ApiAccess;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ApiLogWrites {
    @Insert("""
            INSERT INTO freesia.sys_api_log(creator_id,creator_name,account_id,username,organization_id,session_id,trace_id,client_ip,
                user_agent,country_name,province_name,city_name,isp,country_code,api_time,request_method,request_uri,
                http_status,business_code,result,cost_time_ms,request_size,response_size)
            VALUES(#{creator.id},#{creator.name},#{subject.accountId},#{subject.username},#{subject.organizationId},#{subject.sessionId},
                #{origin.traceId},#{origin.clientIp}::inet,#{origin.userAgent},#{origin.location.countryName},
                #{origin.location.provinceName},#{origin.location.cityName},#{origin.location.isp},#{origin.location.countryCode},
                #{started},#{method},#{route},#{status},#{code},#{result},#{duration},#{requestSize},#{responseSize})
            """)
    int insert(ApiAccess access);
}
