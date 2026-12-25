package com.freesia.system.audit.internal.operation.dto;

import com.freesia.system.audit.api.OperationContext;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Only explicitly supported snapshots may cross the JSONB boundary. */
public final class OperationContexts {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private OperationContexts() {}

    public static String encode(String target, OperationContext context) {
        if (context == null) return null;
        if (!(context instanceof OperationContext.Archive) || !"LOG_ARCHIVE".equals(target)) {
            throw new IllegalArgumentException("Mismatched operation context");
        }
        return JSON.writeValueAsString(context);
    }

    public static OperationContext read(String target, String raw) {
        if (!"LOG_ARCHIVE".equals(target) || raw == null || raw.length() > 2048) return null;
        try {
            var tree = JSON.readTree(raw);
            var snapshot = JSON.treeToValue(tree, OperationContext.Archive.class);
            // Reject coercions, defaulted missing fields, and non-canonical or unsafe labels.
            return snapshot != null && tree.equals(JSON.readTree(encode(target, snapshot))) ? snapshot : null;
        } catch (JacksonException | IllegalArgumentException invalid) {
            return null;
        }
    }
}
