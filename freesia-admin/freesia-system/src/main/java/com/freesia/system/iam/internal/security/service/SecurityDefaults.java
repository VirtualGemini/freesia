package com.freesia.system.iam.internal.security.service;

import java.time.Duration;

final class SecurityDefaults {
    static final String APPLICATION = "Freesia";
    static final Duration EMAIL_CODE_LIFETIME = Duration.ofMinutes(5);

    private SecurityDefaults() {}
}
