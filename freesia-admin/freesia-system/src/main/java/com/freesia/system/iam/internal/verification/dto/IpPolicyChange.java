package com.freesia.system.iam.internal.verification.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;

public record IpPolicyChange(Integer maxRequests, Integer windowSeconds) {
    @JsonAnySetter public void unknown(String name, Object value) { throw new ApiException(CommonErrorCode.BAD_REQUEST); }
    public void validate() {
        if ((maxRequests != null && maxRequests < 1) || windowSeconds == null || windowSeconds < 1 || windowSeconds > 86400)
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
    }
}
