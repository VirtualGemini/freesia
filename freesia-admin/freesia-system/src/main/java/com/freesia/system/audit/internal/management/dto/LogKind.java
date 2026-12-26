package com.freesia.system.audit.internal.management.dto;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;

/** Only these constants supply SQL identifiers and permission prefixes. */
public enum LogKind {
    LOGIN("login", "account_id", "event_time", "eventTime", "host(client_ip)"),
    API("api", "account_id", "api_time", "apiTime", "host(client_ip)"),
    OPERATION("operation", "actor_id", "occurred_at", "operationTime", "source_ip");

    public final String key, table, owner, time, timeField, ip;

    LogKind(String key, String owner, String time, String timeField, String ip) {
        this.key = key;
        this.table = "freesia.sys_" + key + "_log";
        this.owner = owner;
        this.time = time;
        this.timeField = timeField;
        this.ip = ip;
    }

    public String queryPermission() { return auditAction("query"); }
    public String archivePermission() { return auditAction("archive"); }

    /** System events share the log prefix but are never assignable button permissions. */
    public String auditAction(String action) { return "system:log:" + key + ":" + action; }

    public static LogKind from(String value) {
        for (var kind : values()) if (kind.key.equals(value)) return kind;
        throw new ApiException(CommonErrorCode.NOT_FOUND);
    }
}
