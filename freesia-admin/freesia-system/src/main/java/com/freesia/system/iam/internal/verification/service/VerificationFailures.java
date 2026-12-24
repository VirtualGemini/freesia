package com.freesia.system.iam.internal.verification.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.token.service.TokenDigests;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.UUID;

/** Adapted from the original verification Lua: retain facts instead of freezing an old lock TTL. */
@Component
public class VerificationFailures {
    private static final DefaultRedisScript<Long> TRANSITION = new DefaultRedisScript<>("""
            local clock=redis.call('TIME')
            local now=tonumber(clock[1])+tonumber(clock[2])/1000000
            local current={maximum=tonumber(ARGV[2]),window=tonumber(ARGV[3]),
                pause=tonumber(ARGV[4]),version=tonumber(ARGV[5])}
            redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now-172800)
            local failures=redis.call('ZRANGE',KEYS[1],0,-1,'WITHSCORES')
            -- Expire facts under the rule that actually governed each interval.
            -- A later extension can keep a live restriction, but cannot revive an expired one.
            local function evaluate(rule,when)
                local started=0
                local count=0
                local trigger=0
                local keep=1
                for i=2,#failures,2 do
                    local at=tonumber(failures[i])
                    if trigger>0 and at>=trigger+rule.pause then
                        started=0 count=0 trigger=0 keep=i-1
                    end
                    if trigger==0 then
                        if started==0 or at-started>=rule.window then
                            started=at count=0 keep=i-1
                        end
                        count=count+1
                        if count>=rule.maximum then trigger=at end
                    end
                end
                local blocked=trigger>0 and when<trigger+rule.pause
                if not blocked and (trigger>0 or (started>0 and when-started>=rule.window)) then
                    keep=#failures+1
                end
                if keep>1 then
                    for i=1,keep-1,2 do redis.call('ZREM',KEYS[1],failures[i]) end
                    local retained={}
                    for i=keep,#failures do retained[#retained+1]=failures[i] end
                    failures=retained
                end
                return blocked
            end
            local saved=redis.call('GET',KEYS[2])
            if saved then
                local previous=cjson.decode(saved)
                if previous.version>current.version then return -1 end
                for _,change in ipairs(cjson.decode(ARGV[7])) do
                    if change.version>previous.version then
                        evaluate(previous,change.at)
                        evaluate(change,change.at)
                        previous=change
                    end
                end
            end
            redis.call('SET',KEYS[2],cjson.encode(current),'EX',172800)
            if evaluate(current,now) then return 0 end
            if ARGV[1]=='success' then redis.call('DEL',KEYS[1]) return 1 end
            if ARGV[1]=='failure' then
                redis.call('ZADD',KEYS[1],now,ARGV[6])
                redis.call('EXPIRE',KEYS[1],172800)
            end
            return 1
            """, Long.class);
    private final StringRedisTemplate valkey;
    private final VerificationPolicies policies;
    public VerificationFailures(StringRedisTemplate valkey, VerificationPolicies policies) { this.valkey=valkey;this.policies=policies; }
    public void check(String scene, String account, String ip) { transition(scene, account, ip, "check"); }
    public void failed(String scene, String account, String ip) { transition(scene, account, ip, "failure"); }
    public void succeeded(String scene, String account, String ip) { transition(scene, account, ip, "success"); }
    private void transition(String scene, String account, String ip, String action) {
        String key = "freesia:iam:" + ("password".equals(scene) ? "password-failures:" : "verification-failures:" + scene + ":")
                + TokenDigests.digest(account + "\0" + ip) + ":events";
        Long result=policies.withPolicy(scene, snapshot -> {
            var policy=snapshot.policy();
            return valkey.execute(TRANSITION, List.of(key,key+":rule"), action,
                    Integer.toString(policy.maxAttempts()),Integer.toString(policy.windowSeconds()),
                    Integer.toString(policy.recoverySeconds()),Long.toString(policy.version()),UUID.randomUUID().toString(),
                    snapshot.changes());
        });
        if (Long.valueOf(1).equals(result)) return;
        if (Long.valueOf(0).equals(result)) throw new ApiException(
                "password".equals(scene) ? IamErrorCode.PASSWORD_PAUSED : IamErrorCode.VERIFICATION_PAUSED);
        throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
    }
}
