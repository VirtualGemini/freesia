package com.freesia.system.iam.internal.auth.config;

import java.util.Set;

/** Browser session protocol shared by the request filter, controller and API documentation. */
public final class BrowserCredentials {
    private BrowserCredentials() {}

    public static final String COOKIE = "freesia_refresh";
    public static final String SESSION_HEADER = "X-Freesia-Session";
    public static final String CSRF_HEADER = "X-Freesia-CSRF";
    public static final String CSRF_VALUE = "1";
    public static final Set<String> ENDPOINTS = Set.of("/api/auth/login", "/api/auth/refresh", "/api/auth/logout",
            "/api/auth/forgot-password/code", "/api/auth/forgot-password/reset",
            "/api/auth/login-code/send", "/api/auth/login-code/login", "/api/auth/mfa/challenge/verify",
            "/api/auth/mfa/challenge/send-code");
}
