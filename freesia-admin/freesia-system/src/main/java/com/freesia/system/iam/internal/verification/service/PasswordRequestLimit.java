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

/** Optional per-source password request limit; independent of credential failure counts. */
@Component
public class PasswordRequestLimit {
    private static final DefaultRedisScript<Long> REQUEST = new DefaultRedisScript<>("""
            local clock=redis.call('TIME')
            local now=tonumber(clock[1])+tonumber(clock[2])/1000000
            local seen=tonumber(redis.call('GET',KEYS[2]) or '-1')
            if seen>tonumber(ARGV[3]) then return -1 end
            redis.call('SET',KEYS[2],ARGV[3],'EX',86400)
            redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now-86400)
            local count=redis.call('ZCOUNT',KEYS[1],'('..(now-tonumber(ARGV[2])),'+inf')
            if count>=tonumber(ARGV[1]) then return 0 end
            redis.call('ZADD',KEYS[1],now,ARGV[4])
            redis.call('EXPIRE',KEYS[1],86400)
            return 1
            """, Long.class);
    private final VerificationPolicies policies;
    private final StringRedisTemplate valkey;
    public PasswordRequestLimit(VerificationPolicies policies, StringRedisTemplate valkey) {
        this.policies=policies; this.valkey=valkey;
    }
    public void request(String ip) {
        String key="freesia:iam:password-requests:"+TokenDigests.digest(ip);
        Long result=policies.withIp(policy -> {
            if (policy.maxRequests()==null) return 1L;
            return valkey.execute(REQUEST,List.of(key,key+":revision"),policy.maxRequests().toString(),
                    ""+policy.windowSeconds(),""+policy.version(),UUID.randomUUID().toString());
        });
        if (Long.valueOf(1).equals(result)) return;
        if (Long.valueOf(0).equals(result)) throw new ApiException(IamErrorCode.VERIFICATION_PAUSED);
        throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
    }
}
