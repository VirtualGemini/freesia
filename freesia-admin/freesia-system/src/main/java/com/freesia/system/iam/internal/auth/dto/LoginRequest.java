package com.freesia.system.iam.internal.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message="{iam.validation.login-identifier-required}")
        @Size(max = LoginRequest.MAX_IDENTIFIER_LENGTH, message = "{iam.validation.login-identifier-length}") String userName,
        @NotBlank(message="{iam.validation.password-required}") String password) {
    public static final int MAX_IDENTIFIER_LENGTH = 254;
    @Override public String toString() { return "LoginRequest[redacted]"; }
}
