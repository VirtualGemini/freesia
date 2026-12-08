package com.freesia.system.notification.internal.account.dto;

import java.util.UUID;

/** Integer fields are validated before coercion: decimal and numeric-string priorities are not accepted. */
public record AccountCommand(UUID id, String name, UUID groupId, String username, String password,
                             String fromAddress, String fromName, String replyTo, String host, Object port,
                             Object sslEnabled, Object starttls, Object priority, Object enabled, String remark) {
    @Override public String toString() { return "AccountCommand[redacted]"; }
}
