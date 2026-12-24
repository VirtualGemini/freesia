package com.freesia.system.audit.internal.access.dto;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.audit.ClientOrigin;
import com.freesia.system.audit.api.AuditAuthority.Subject;

import java.time.Instant;

/** Bounded immutable metadata only. No servlet, header map, exception or payload crosses the queue. */
public record ApiAccess(Subject subject, ClientOrigin origin, Instant started, String method, String route,
                        int status, Integer code, long duration, Long requestSize, Long responseSize) {
    public Creator creator() { return subject == null ? Creator.SYSTEM : Creator.from(subject); }
    public int result() { return status < 400 && (code == null || code == 200) ? 1 : 0; }
}
