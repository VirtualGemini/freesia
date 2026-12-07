package com.freesia.system.notification.internal.account.dto;

import java.time.Instant;
import java.util.UUID;

/** Transport-only snapshot. Never serialize it into a management response or exception. */
public record SenderAccount(UUID id, UUID groupId, String name, String username, String secretCipher,
                            String secretKeyVersion, String fromAddress, String fromName, String replyTo,
                            String host, int port, String tlsMode, int priority, boolean enabled,
                            boolean groupEnabled, long configVersion, Instant createdAt) {
    @Override public String toString() { return "SenderAccount[id=" + id + "]"; }
}
