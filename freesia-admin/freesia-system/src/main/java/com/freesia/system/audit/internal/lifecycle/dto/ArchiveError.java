package com.freesia.system.audit.internal.lifecycle.dto;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.ErrorCode;

public enum ArchiveError implements ErrorCode {
    POLICY(14001, 400, "policy"), DESTINATION(14002, 409, "destination"),
    BUSY(14003, 409, "busy"), EMPTY(14004, 409, "empty"), INTEGRITY(14005, 503, "integrity"),
    PERIOD(14006, 400, "period");
    @Override public String auditPrefix() { return "ARCHIVE_"; }

    private final int code, status;
    private final String key;
    ArchiveError(int code, int status, String suffix) {
        this.code = code; this.status = status; this.key = "audit.error." + suffix;
    }
    public int code() { return code; }
    public String i18nKey() { return key; }
    public int httpStatus() { return status; }
    public String message() { return name(); }
    public ApiException error() { return new ApiException(this); }
}
