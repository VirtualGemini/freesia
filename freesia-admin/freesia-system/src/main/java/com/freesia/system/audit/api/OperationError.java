package com.freesia.system.audit.api;

import com.freesia.common.error.ErrorCode;

/** Keep the service-unavailable response code, but do not advise a blind retry. */
public enum OperationError implements ErrorCode {
    UNCONFIRMED;

    @Override public int code() { return 503; }
    @Override public int httpStatus() { return 503; }
    @Override public String i18nKey() { return "audit.error.operation-unconfirmed"; }
    @Override public String message() { return "Operation outcome unconfirmed"; }
}
