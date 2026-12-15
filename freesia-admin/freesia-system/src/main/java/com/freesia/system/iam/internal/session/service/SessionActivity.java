package com.freesia.system.iam.internal.session.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.session.dto.PresenceAccount;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The activity timestamp lives and expires with its session. It never renews credentials. */
@Component
public class SessionActivity {
    private static final String ONLINE = "1";
    private static final String OFFLINE = "2";
    private static final String AWAY = "3";
    private static final long REPORT_INTERVAL_MS = Duration.ofMinutes(1).toMillis();
    private static final long AWAY_AFTER = Duration.ofMinutes(5).toMillis();
    private static final long OFFLINE_AFTER = Duration.ofMinutes(30).toMillis();
    private static final DefaultRedisScript<Long> REPORT = new DefaultRedisScript<>("""
            local s = redis.call('hmget', KEYS[1], 'active', 'account', 'deadline', 'lastActiveAt')
            if s[1] ~= '1' or s[2] ~= ARGV[1] or not s[3] or tonumber(s[3])*1000 <= tonumber(ARGV[2]) then
                return 0
            end
            if s[4] and tonumber(s[4]) > tonumber(ARGV[2]) - tonumber(ARGV[3]) then return 1 end
            redis.call('hset', KEYS[1], 'lastActiveAt', ARGV[2])
            return 1
            """, Long.class);

    // The account index can outlive individual sessions. Only current, activated sessions count.
    private static final DefaultRedisScript<List> LATEST = new DefaultRedisScript<>("""
            local result = {}
            for i, index in ipairs(KEYS) do
                local latest = 0
                for _, sid in ipairs(redis.call('smembers', index)) do
                    local s = redis.call('hmget', ARGV[1]..sid, 'active', 'account', 'version', 'deadline', 'lastActiveAt')
                    if s[1] == '1' and s[2] == ARGV[2*i+1] and s[3] == ARGV[2*i+2]
                        and s[4] and tonumber(s[4])*1000 > tonumber(ARGV[2]) and s[5] then
                        latest = math.max(latest, tonumber(s[5]))
                    end
                end
                result[i] = latest
            end
            return result
            """, List.class);

    private final StringRedisTemplate valkey;
    private final Clock clock;

    SessionActivity(StringRedisTemplate valkey, @Qualifier("activityClock") ObjectProvider<Clock> clocks) {
        this.valkey = valkey;
        this.clock = clocks.getIfAvailable(Clock::systemUTC);
    }

    public void report(Sessions.Session session) {
        Long updated = valkey.execute(REPORT, List.of(Sessions.key(session.sessionId())),
                session.accountId().toString(), Long.toString(clock.millis()), Long.toString(REPORT_INTERVAL_MS));
        if (updated == null) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        if (updated == 0) throw new ApiException(IamErrorCode.SESSION_INVALID);
    }

    public static boolean validFilter(String value) {
        return value.isEmpty() || ONLINE.equals(value) || AWAY.equals(value) || OFFLINE.equals(value);
    }

    public Instant now() { return clock.instant(); }

    public Map<UUID, String> statuses(List<PresenceAccount> accounts, Instant asOf) {
        if (accounts.isEmpty()) return Map.of();
        var keys = new ArrayList<String>();
        var args = new ArrayList<String>();
        args.add(Sessions.key(""));
        args.add(Long.toString(asOf.toEpochMilli()));
        for (PresenceAccount account : accounts) {
            keys.add(Sessions.accountSessions(account.id()));
            args.add(account.id().toString());
            args.add(Long.toString(account.sessionVersion()));
        }
        List<?> latest = valkey.execute(LATEST, keys, args.toArray());
        if (latest == null || latest.size() != accounts.size()) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        var result = new HashMap<UUID, String>();
        for (int i = 0; i < accounts.size(); i++) {
            PresenceAccount account = accounts.get(i);
            result.put(account.id(), status(account, (Long) latest.get(i), asOf));
        }
        return result;
    }

    private static String status(PresenceAccount account, long last, Instant asOf) {
        if (!account.enabled() || last == 0) return OFFLINE;
        long age = asOf.toEpochMilli() - last;
        if (age >= OFFLINE_AFTER) return OFFLINE;
        return age >= AWAY_AFTER ? AWAY : ONLINE;
    }
}
