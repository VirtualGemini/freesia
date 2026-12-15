package com.freesia.system.iam.internal.session.dto;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;

/** Wire codes are independent of the account's enabled/abnormal status. */
public enum PresenceStatus {
    ONLINE("1"), AWAY("3"), OFFLINE("2");

    private final String code;
    PresenceStatus(String code) { this.code = code; }
    public String code() { return code; }

    public static PresenceStatus fromCode(String code) {
        for (var status : values()) if (status.code.equals(code)) return status;
        throw new ApiException(CommonErrorCode.BAD_REQUEST);
    }
}
