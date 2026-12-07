package com.freesia.system.notification.internal.account.dto;

import java.util.UUID;
import java.time.Instant;

public record MailAccountView(UUID id, String name, UUID groupId, String groupName, boolean passwordSet,
                              String username, String fromAddress, String fromName, String replyTo, String host, int port,
                              int sslEnabled, int starttls, int priority, int enabled, String remark, int failCount,
                              Instant nextRetryTime, String healthStatus, Instant createTime, Instant updateTime) {}
