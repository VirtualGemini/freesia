package com.freesia.system.brand.api;

/** Resolve display names at delivery or provisioning time, never during startup. */
@FunctionalInterface
public interface ProductNames {
    /** Both names belong to the same revision, with legacy and default fallbacks already applied. */
    Snapshot snapshot();

    default String forLanguage(String language) {
        return snapshot().forLanguage(language);
    }

    record Snapshot(String zh, String en) {
        public String forLanguage(String language) {
            return "en".equalsIgnoreCase(language) ? en : zh;
        }
    }
}
