package com.freesia.system.file.internal.metadata.dto;

import java.time.Instant;
import java.util.UUID;

/** No storage key, credential or physical path leaves the module. */
public record FileView(UUID id, UUID configId, int storage, String name, String url, String type, long size,
                       UUID createBy, UUID organizationId, Instant uploadTime, String visibility, String state) {}
