package com.freesia.system.audit.internal.operation.query;

import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.system.audit.internal.operation.dto.OperationObservation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.*;

/** Narrow write-observation seam; full log filtering and organization-aware browsing belong to 13. */
@Component
public class OperationAuditQueries implements OperationReceipts {
    private final JdbcClient jdbc;
    public OperationAuditQueries(JdbcClient jdbc) { this.jdbc=jdbc; }
    @Override public boolean confirms(UUID correlation, String action, String outcome) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM freesia.sys_operation_log
                WHERE correlation_id=:correlation AND action=:action AND outcome_code=:outcome)
                """).param("correlation", correlation).param("action", action).param("outcome", outcome)
                .query(Boolean.class).single();
    }

    public List<OperationObservation> observations(UUID actor,String target) {
        return jdbc.sql("""
                SELECT action,target_type,target_id,result,outcome_code,trace_id,occurred_at,correlation_id,source_ip
                FROM freesia.sys_operation_log WHERE actor_id=:actor AND target_id=:target
                ORDER BY occurred_at DESC,id DESC LIMIT 100
                """).param("actor",actor).param("target",target).query((rs,n)->{
                    return new OperationObservation(rs.getString("action"),rs.getString("target_type"),rs.getString("target_id"),
                            rs.getInt("result")==1,rs.getString("outcome_code"),rs.getString("trace_id"),rs.getTimestamp("occurred_at").toInstant(),
                            rs.getObject("correlation_id", UUID.class), rs.getString("source_ip"));
                }).list();
    }
}
