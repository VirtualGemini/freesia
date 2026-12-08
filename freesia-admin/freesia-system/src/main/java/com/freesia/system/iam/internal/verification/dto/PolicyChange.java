package com.freesia.system.iam.internal.verification.dto;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.fasterxml.jackson.annotation.JsonAnySetter;

public record PolicyChange(Integer maxAttempts, Integer windowSeconds, Integer recoverySeconds) {
    @JsonAnySetter public void unknown(String name, Object value) { throw new ApiException(CommonErrorCode.BAD_REQUEST); }
    public void validate() {
        if (maxAttempts == null || maxAttempts < 1 || maxAttempts > 100
                || windowSeconds == null || windowSeconds < 1 || windowSeconds > 86400
                || recoverySeconds == null || recoverySeconds < 1 || recoverySeconds > 86400) {
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        }
    }
}
