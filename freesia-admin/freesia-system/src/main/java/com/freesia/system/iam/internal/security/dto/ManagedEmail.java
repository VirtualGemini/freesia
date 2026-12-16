package com.freesia.system.iam.internal.security.dto;

/** Account-locked snapshot for a management change, including disabled accounts. */
public record ManagedEmail(String email, boolean verified, boolean mfa, long version, String language) {
    @Override public String toString() { return "ManagedEmail[redacted]"; }
}
