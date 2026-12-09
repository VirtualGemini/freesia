package com.freesia.system.iam.internal.availability.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Shared availability gate for startup and public flows whose responses must not disclose identity. */
@Component
public class ValkeyAvailability implements InitializingBean {
    private final StringRedisTemplate valkey;
    ValkeyAvailability(StringRedisTemplate valkey) { this.valkey = valkey; }
    @Override public void afterPropertiesSet() {
        try { ping(); }
        catch (RuntimeException failure) { throw new IllegalStateException("Valkey is required at startup", failure); }
    }
    public void requireAvailable() {
        try { ping(); }
        catch (RuntimeException failure) { throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE); }
    }
    private void ping() {
        String response = valkey.execute((org.springframework.data.redis.core.RedisCallback<String>) connection -> connection.ping());
        if (!"PONG".equals(response)) throw new IllegalStateException("Valkey ping failed");
    }
}
