package com.freesia.system.audit.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Successful sign-ins only. Never share raw headers, addresses or other audit details. */
public interface DeviceHistory {
    record SignIn(String sessionId, Instant time, ClientAgent agent, String countryCode,
                  String countryName, String provinceName, String cityName) {}

    List<SignIn> recent(UUID owner, Collection<String> active);
}
