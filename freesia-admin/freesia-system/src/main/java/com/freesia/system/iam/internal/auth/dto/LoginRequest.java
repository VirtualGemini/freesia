package com.freesia.system.iam.internal.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @Schema(description = "iam.message.openapi.login-identifier")
        @NotBlank(message="{iam.validation.login-identifier-required}")
        @Size(max = LoginRequest.MAX_IDENTIFIER_LENGTH, message = "{iam.validation.login-identifier-length}") String userName,
        @Schema(description = "iam.message.openapi.password", format = "password", accessMode = Schema.AccessMode.WRITE_ONLY)
        @NotBlank(message="{iam.validation.password-required}") String password) {
    public static final int MAX_IDENTIFIER_LENGTH = 254;
    @Override public String toString() { return "LoginRequest[redacted]"; }
}
