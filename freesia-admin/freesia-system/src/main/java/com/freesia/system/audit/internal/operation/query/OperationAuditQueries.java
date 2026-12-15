package com.freesia.system.audit.internal.operation.query;

import com.freesia.system.audit.api.OperationReceipts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Internal receipt check for uncertain writes. Never exposed as a log query. */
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
}
