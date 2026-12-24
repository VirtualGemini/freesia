package com.freesia.system.file.internal.management.dto;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.error.ErrorCode;

public enum FileError implements ErrorCode {
    INVALID(13001, 400, "file.error.invalid", "Invalid file or storage settings"),
    MISSING(13002, 404, "file.error.missing", "File or storage not found"),
    REFERENCED(13003, 409, "file.error.referenced", "Storage is default or still in use"),
    NO_TARGET(13004, 503, "file.error.no-target", "No storage is available for uploads"),
    WRITE(13005, 502, "file.error.write", "Storage write failed"),
    READ(13006, 502, "file.error.read", "Storage read or verification failed"),
    CLEANUP(13007, 502, "file.error.cleanup", "Cleanup failed; an object may remain"),
    UNCERTAIN(13008, 503, "file.error.uncertain", "Storage operation outcome not confirmed"),
    BUSY(13009, 409, "file.error.busy", "File operation in progress or state changed"),
    WRITE_CLEANUP(13010, 502, "file.error.write-cleanup", "Storage write and cleanup failed"),
    READ_CLEANUP(13011, 502, "file.error.read-cleanup", "Storage read and cleanup failed"),
    CONNECT(13012, 502, "file.error.connect", "Storage connection failed"),
    AUTH(13013, 502, "file.error.auth", "Storage authentication failed"),
    HOST(13014, 502, "file.error.host", "Untrusted storage host"),
    SECRET(13015, 503, "file.error.secret", "Storage credential unavailable"),
    EXPIRED(13016, 410, "file.error.expired", "Direct upload expired"),
    INCOMPLETE(13017, 409, "file.error.incomplete", "Direct upload is missing or incomplete"),

    // More specific explanations retain the existing API code and HTTP status.
    INVALID_INPUT(INVALID, CommonErrorCode.BAD_REQUEST.i18nKey()),
    AVATAR_INVALID(INVALID, "file.error.avatar-invalid"),
    SETTINGS_MISSING(MISSING, "file.error.settings-missing"),
    SETTINGS_UNAVAILABLE(NO_TARGET, "file.error.settings-unavailable"),
    PROBE_WRITE(WRITE, "file.error.probe-write"),
    PROBE_READ(READ, "file.error.probe-read"),
    PROBE_CLEANUP(CLEANUP, "file.error.probe-cleanup"),
    UPLOAD_INVALID(INVALID, "file.error.upload-invalid"),
    UPLOAD_CONNECT(CONNECT, "file.error.write"),
    UPLOAD_AUTH(AUTH, "file.error.write"),
    UPLOAD_HOST(HOST, "file.error.write"),
    UPLOAD_SECRET(SECRET, "file.error.write"),
    UPLOAD_READ(READ, "file.error.write"),
    DOWNLOAD_SECRET(SECRET, "file.error.read");

    @Override public String auditPrefix() { return "FILE_"; }

    private final int code;
    private final int status;
    private final String key;
    private final String diagnostic;
    FileError(FileError original, String key) {
        this(original.code(), original.httpStatus(), key, original.message());
    }
    FileError(int code, int status, String key, String diagnostic) {
        this.code = code; this.status = status; this.key = key; this.diagnostic = diagnostic;
    }
    @Override public int code() { return code; }
    @Override public int httpStatus() { return status; }
    @Override public String i18nKey() { return key; }
    @Override public String message() { return diagnostic; }
    public ApiException error() { return new ApiException(this); }

    public static boolean unconfirmed(RuntimeException failure) {
        return failure instanceof ApiException api && api.errorCode() == UNCERTAIN;
    }

    /** Only the storage configuration test can tell an operator how to fix the connection. */
    public static ApiException uploadFailure(ApiException failure) {
        if (!(failure.errorCode() instanceof FileError code)) return failure;
        return switch (code) {
            case INVALID -> UPLOAD_INVALID.error();
            case CONNECT -> UPLOAD_CONNECT.error();
            case AUTH -> UPLOAD_AUTH.error();
            case HOST -> UPLOAD_HOST.error();
            case SECRET -> UPLOAD_SECRET.error();
            case READ -> UPLOAD_READ.error();
            default -> failure;
        };
    }
}
