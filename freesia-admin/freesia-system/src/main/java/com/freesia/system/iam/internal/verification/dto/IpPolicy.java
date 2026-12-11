package com.freesia.system.iam.internal.verification.dto;

/** A null maximum disables only the optional shared-IP request cap. */
public record IpPolicy(Integer maxRequests, int windowSeconds, long version) {}
