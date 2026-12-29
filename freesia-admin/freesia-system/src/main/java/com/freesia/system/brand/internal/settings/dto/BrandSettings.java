package com.freesia.system.brand.internal.settings.dto;

import com.freesia.system.brand.api.ProductNames;

import java.util.Map;

/** Only display fields and published image versions. No actor, storage or private file metadata. */
public record BrandSettings(int revision, Map<String, String> values) {
    public ProductNames.Snapshot productNames() {
        String fallback = values.getOrDefault("product", "Freesia");
        return new ProductNames.Snapshot(values.getOrDefault("productZh", fallback), values.getOrDefault("productEn", fallback));
    }
}
