package com.freesia.system.file.internal.metadata.dto;

import java.time.Instant;
import java.util.UUID;

public record DirectUploadTicket(UUID id, String url, Instant expiresAt) {
    @Override public String toString() { return "DirectUploadTicket[redacted]"; }
}
