package com.freesia.system.iam.internal.security.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Passwords are preserved verbatim; all sensitive input diagnostics are redacted. */
public final class SecurityInputs {
    private SecurityInputs() {}
    public record RecoveryEmail(String email) {
        @JsonAnySetter public void unknown(String key, Object value) { throw new IllegalArgumentException("Unexpected field"); }
        @Override public String toString() { return "RecoveryEmail[redacted]"; }
    }
    public record Reset(String email, String code, String newPassword, String confirmPassword) {
        @JsonAnySetter public void unknown(String key, Object value) { throw new IllegalArgumentException("Unexpected field"); }
        @Override public String toString() { return "Reset[redacted]"; }
    }
    public record Proof(String currentPassword, String factor, String code, String purpose) {
        @Override public String toString() { return "Proof[redacted]"; }
    }
    public record Provision(String mode, String currentPassword, String factor, String code) {
        @Override public String toString() { return "Provision[redacted]"; }
    }
    public record Confirm(String proofTicket, String code) {
        @Override public String toString() { return "Confirm[redacted]"; }
    }
    public record EmailCode(String proofTicket, String newEmail, String purpose) {
        @Override public String toString() { return "EmailCode[redacted]"; }
    }
    public record BindEmail(String proofTicket, String newEmail, String newEmailCode) {
        @Override public String toString() { return "BindEmail[redacted]"; }
    }
    private static void requireVersion(Long version) {
        if (version == null || version < 0) throw new IllegalArgumentException("Invalid security version");
    }
    /** Only an explicit JSON null clears the email. Omission is never a clear command. */
    public record ManagedEmailChange(@JsonProperty(required = true) String email, Long securityVersion) {
        public ManagedEmailChange { requireVersion(securityVersion); }
        @JsonAnySetter public void rejectUnknown(String key, Object value) {
            throw new IllegalArgumentException("Unsupported security email field");
        }
        @Override public String toString() { return "ManagedEmailChange[redacted]"; }
    }
    public record EmailActivation(String code, Long securityVersion) {
        public EmailActivation { requireVersion(securityVersion); }
        @Override public String toString() { return "EmailActivation[redacted]"; }
    }
    public record EmailFactor(boolean enabled, String currentPassword, String factor, String code) {
        @Override public String toString() { return "EmailFactor[redacted]"; }
    }
    public record ChangePassword(String currentPassword, String newPassword, String confirmPassword,
                                 String factor, String code, String proofTicket) {
        @Override public String toString() { return "ChangePassword[redacted]"; }
    }
}
