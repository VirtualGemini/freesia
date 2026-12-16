package com.freesia.system.iam.internal.security.dto;

public record ManagedEmailResult(boolean changed, long securityVersion, String notification) {}
