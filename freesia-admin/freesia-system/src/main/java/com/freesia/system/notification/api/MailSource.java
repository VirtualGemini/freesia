package com.freesia.system.notification.api;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;

import java.net.InetAddress;
import java.util.UUID;

/** Captured by the initiating caller; a system task never substitutes the host IP for a client. */
public record MailSource(UUID actorId, String clientIp, String traceId) {
    public MailSource {
        if (clientIp != null) {
            try { clientIp = InetAddress.ofLiteral(clientIp).getHostAddress(); }
            catch (IllegalArgumentException invalid) { throw new ApiException(MailErrorCode.INVALID_INPUT); }
        }
        if (traceId != null && !traceId.matches("[A-Za-z0-9_-]{8,64}")) throw new ApiException(MailErrorCode.INVALID_INPUT);
    }
    public static MailSource system() { return new MailSource(null, null, null); }
}
