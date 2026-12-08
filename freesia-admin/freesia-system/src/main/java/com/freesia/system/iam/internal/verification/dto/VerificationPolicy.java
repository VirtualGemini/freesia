package com.freesia.system.iam.internal.verification.dto;

public record VerificationPolicy(String sceneKey, int maxAttempts, int windowSeconds, int recoverySeconds, long version) {}
