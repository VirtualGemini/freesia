package com.freesia.system.iam.internal.session.service;

import com.freesia.system.audit.api.DeviceHistory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

@Component
public class RecentDevices {
    private final SessionActivity activity;
    private final DeviceHistory history;

    RecentDevices(SessionActivity activity, DeviceHistory history) {
        this.activity = activity;
        this.history = history;
    }

    public record Device(String sessionId, boolean current, boolean active, Instant signedInAt, Instant lastUsedAt,
                         String browser, String os, String deviceType, String countryCode, String countryName,
                         String provinceName, String cityName) {}

    public List<Device> list(Sessions.Session current) {
        var active = activity.devices(current);
        var devices = new LinkedHashMap<String, Device>();
        for (var login : history.recent(current.accountId(), active.keySet())) {
            var sid = login.sessionId();
            var last = active.get(sid);
            var agent = login.agent();
            devices.putIfAbsent(sid, new Device(sid, current.sessionId().equals(sid), last != null, login.time(),
                    last != null && last.isAfter(login.time()) ? last : login.time(), agent.browser(), agent.os(),
                    agent.device(), login.countryCode(), login.countryName(), login.provinceName(), login.cityName()));
        }
        // Audit retention must never hide a session that the user can still revoke.
        active.forEach((sid, last) -> devices.putIfAbsent(sid, new Device(sid, current.sessionId().equals(sid), true,
                null, last.equals(Instant.EPOCH) ? null : last, null, null, null, null, null, null, null)));
        return devices.values().stream().sorted(Comparator.comparing(Device::current).reversed()
                .thenComparing(Device::active, Comparator.reverseOrder())
                .thenComparing(Device::lastUsedAt, Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }
}
