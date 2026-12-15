package com.freesia.system.iam.internal.account.dto;

import java.time.Instant;

public record AccountSearch(String username, String email, String remark, String status, String activeStatus,
                            Instant createdAfter, Instant createdBefore, Instant updatedAfter, Instant updatedBefore) {}
