package com.freesia.system.audit.api;

import com.freesia.common.audit.ClientOrigin;
import jakarta.servlet.http.HttpServletRequest;

/** Same trusted address and offline lookup as the authentication and rate limiting paths. */
public interface AuditOrigins {
    ClientOrigin from(HttpServletRequest request);
}
