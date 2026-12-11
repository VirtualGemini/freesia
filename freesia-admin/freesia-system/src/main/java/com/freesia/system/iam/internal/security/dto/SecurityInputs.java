package com.freesia.system.iam.internal.security.dto;

/** Passwords are preserved verbatim; all sensitive input diagnostics are redacted. */
public final class SecurityInputs {
    private SecurityInputs() {}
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
    public record EmailFactor(boolean enabled, String currentPassword, String factor, String code) {
        @Override public String toString() { return "EmailFactor[redacted]"; }
    }
    public record ChangePassword(String currentPassword, String newPassword, String confirmPassword,
                                 String factor, String code, String proofTicket) {
        @Override public String toString() { return "ChangePassword[redacted]"; }
    }
}
