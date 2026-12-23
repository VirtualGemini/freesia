package com.freesia.system.file.internal.storage.dto;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Immutable physical revision joined with the current credential for that exact endpoint. */
public record Location(UUID configId, UUID revisionId, int storage, Target target, Access access) {
    public record Target(String basePath, String endpoint, Integer port, String mode, String bucket,
                         String region, boolean pathStyle) {
        public String authority() { return port == null ? endpoint : endpoint + ":" + port; }
    }
    public record Access(String version, String cipher, String hostKey) {
        @Override public String toString() { return "Access[redacted]"; }
    }
    public boolean needsCredentials() { return target.endpoint() != null && access == null; }
    public String basePath() { return target.basePath; }
    public Map<String, Object> settings() {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("basePath", basePath());
        if (storage == 11 || storage == 12) {
            fields.put("host", target.endpoint);
            fields.put("port", target.port);
            if (storage == 11) fields.put("mode", target.mode);
            else if (access != null) fields.put("hostKey", access.hostKey);
        } else if (storage == 20) {
            fields.put("endpoint", target.endpoint);
            fields.put("bucket", target.bucket);
            fields.put("region", target.region);
            fields.put("enablePathStyleAccess", target.pathStyle);
        }
        return fields;
    }
}
