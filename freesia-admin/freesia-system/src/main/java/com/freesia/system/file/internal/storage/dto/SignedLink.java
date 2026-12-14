package com.freesia.system.file.internal.storage.dto;

import java.time.Instant;

public record SignedLink(String url, Instant expiresAt) {
    @Override public String toString() { return "SignedLink[redacted]"; }
}
