package com.freesia.system.iam.internal.session.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.session.dto.PresenceAccount;
import com.freesia.system.iam.internal.session.dto.PresenceStatus;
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
    // Bound reads across all account/session batches, not just each individual Valkey call.
    public static final int QUERY_SECONDS = 5;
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

    // One incremental scan per account. A long-lived index may still name expired sessions.
    // Each key has three arguments: account ID, session generation and opaque scan cursor.
    private static final DefaultRedisScript<List> LATEST = new DefaultRedisScript<>("""
            local result = {}
            for i, index in ipairs(KEYS) do
                local base = (i - 1) * 3 + 3
                local batch = redis.call('sscan', index, ARGV[base+2], 'COUNT', 32)
                local latest = 0
                for _, sid in ipairs(batch[2]) do
                    local s = redis.call('hmget', ARGV[1]..sid, 'active', 'account', 'version', 'deadline', 'lastActiveAt')
                    if s[1] == '1' and s[2] == ARGV[base] and s[3] == ARGV[base+1]
                        and s[4] and tonumber(s[4])*1000 > tonumber(ARGV[2]) and s[5] then
                        latest = math.max(latest, tonumber(s[5]))
                    end
                end
                result[i] = {batch[1], latest}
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
        Long accepted = valkey.execute(REPORT, List.of(Sessions.key(session.sessionId())),
                session.accountId().toString(), Long.toString(clock.millis()), Long.toString(REPORT_INTERVAL_MS));
        if (accepted == null) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        if (accepted == 0) throw new ApiException(IamErrorCode.SESSION_INVALID);
    }

    public Instant now() { return clock.instant(); }

    public Map<UUID, PresenceStatus> statuses(List<PresenceAccount> accounts, Instant asOf) {
        var result = new HashMap<UUID, PresenceStatus>();
        var pending = new ArrayList<Scan>();
        for (var account : accounts) {
            if (account.enabled()) pending.add(new Scan(account, "0", 0));
            else result.put(account.id(), PresenceStatus.OFFLINE);
        }
        var deadline = asOf.plusSeconds(QUERY_SECONDS);
        while (!pending.isEmpty()) {
            checkDeadline(deadline);
            var batches = scan(pending, asOf);
            var remaining = new ArrayList<Scan>();
            for (int i = 0; i < pending.size(); i++) {
                Scan previous = pending.get(i);
                var batch = (List<?>) batches.get(i);
                String cursor = (String) batch.getFirst();
                long last = Math.max(previous.latest(), (Long) batch.getLast());
                if (cursor.equals("0")) result.put(previous.account().id(), status(last, asOf));
                else remaining.add(new Scan(previous.account(), cursor, last));
            }
            pending = remaining;
        }
        checkDeadline(deadline);
        return result;
    }

    private void checkDeadline(Instant deadline) {
        if (!clock.instant().isBefore(deadline)) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
    }

    private record Scan(PresenceAccount account, String cursor, long latest) {}

    private List<?> scan(List<Scan> pending, Instant asOf) {
        var keys = new ArrayList<String>();
        var args = new ArrayList<String>();
        args.add(Sessions.key(""));
        args.add(Long.toString(asOf.toEpochMilli()));
        for (var scan : pending) {
            var account = scan.account();
            keys.add(Sessions.accountSessions(account.id()));
            args.add(account.id().toString());
            args.add(Long.toString(account.sessionVersion()));
            args.add(scan.cursor());
        }
        List<?> batches = valkey.execute(LATEST, keys, args.toArray());
        if (batches == null || batches.size() != pending.size()) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        return batches;
    }

    private static PresenceStatus status(long last, Instant asOf) {
        long age = asOf.toEpochMilli() - last;
        if (last == 0 || age >= OFFLINE_AFTER) return PresenceStatus.OFFLINE;
        return age >= AWAY_AFTER ? PresenceStatus.AWAY : PresenceStatus.ONLINE;
    }
}
