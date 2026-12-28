package com.freesia.system.brand.api;

/** Resolve the product display name at delivery or provisioning time, not during startup. */
@FunctionalInterface
public interface ProductNames {
    String forLanguage(String language);
}
