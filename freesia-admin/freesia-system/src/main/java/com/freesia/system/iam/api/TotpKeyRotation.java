package com.freesia.system.iam.api;

/** Rotate bindings to the deployment's current key. Retain the old key while any bindings remain. */
public interface TotpKeyRotation {
    record Result(long rotated, long remaining) {}

    Result rotate(String fromVersion, String toVersion);
}
