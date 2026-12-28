package com.freesia.system.brand.internal.settings.dto;

import java.util.Map;

/** Only display fields and published image versions. No actor, storage or private file metadata. */
public record BrandSettings(int revision, Map<String, String> values) {
    public String product(String language) {
        String suffix = "en".equalsIgnoreCase(language) ? "En" : "Zh";
        return values.getOrDefault("product" + suffix, values.getOrDefault("product", "Freesia"));
    }
}
