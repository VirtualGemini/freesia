package com.freesia.system.iam.internal.security.dto;

public record SecurityChange(boolean changed, boolean requiresLogin, String notification) {}
