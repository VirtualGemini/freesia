package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.token.service.TokenDigests;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** Short-lived, purpose-bound proofs. Secrets are encrypted, proof locators are only stored as digests. */
@Component
public class SecurityProofs {
    public static final int TTL = 300;
    private static final String PREFIX = "freesia:iam:security-proof:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DefaultRedisScript<Long> CREATE = new DefaultRedisScript<>("""
            local previous=redis.call('get',KEYS[2])
            if ARGV[3]=='replace' and previous then redis.call('del',previous) end
            redis.call('set',KEYS[1],ARGV[1],'EX',ARGV[2])
            redis.call('set',KEYS[2],KEYS[1],'EX',ARGV[2])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> CONSUME = new DefaultRedisScript<>("""
            if redis.call('get',KEYS[1])~=ARGV[1] then return 0 end
            redis.call('del',KEYS[1])
            if redis.call('get',KEYS[2])==KEYS[1] then redis.call('del',KEYS[2]) end
            return 1
            """, Long.class);
    private final VerificationPolicies policies;
    private final RuntimeLogMessages logs;
    private final StringRedisTemplate valkey;
    private final JsonMapper json;
    public SecurityProofs(StringRedisTemplate valkey, JsonMapper json, RuntimeLogMessages logs, VerificationPolicies policies) {
        this.policies = policies;
        this.logs = logs;
        this.valkey = valkey; this.json = json;
    }

    public record Proof(UUID account, String purpose, long sessionVersion, long securityVersion,
                        String cipher, String keyVersion, Long loginGeneration) {
        @Override public String toString() { return "SecurityProof[redacted]"; }
    }
    public String issue(SecurityRecord account, String purpose, String cipher, String keyVersion) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Proof issuance requires an account-locked transaction");
        String token = token();
        var proof = new Proof(account.accountId(), purpose, account.sessionVersion(), account.state().securityVersion(),
                cipher, keyVersion, "LOGIN".equals(purpose) ? policies.lockLogin(account.accountId(), false) : null);
        final Long issued;
        try {
            issued = valkey.execute(CREATE, List.of(key(token), slot(proof)), json.writeValueAsString(proof),
                    "" + TTL, "LOGIN".equals(purpose) ? "independent" : "replace");
        } catch (RuntimeException uncertain) { discard(token, proof); throw uncertain; }
        if (!Long.valueOf(1).equals(issued))
            throw invalid();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) discard(token, proof);
            }
        });
        return token;
    }
    public Proof peek(String token) {
        validateToken(token);
        String stored = valkey.opsForValue().get(key(token));
        if (stored == null) throw invalid();
        try { return json.readValue(stored, Proof.class); }
        catch (RuntimeException malformed) { throw invalid(); }
    }
    public Proof require(String token, SecurityRecord current, String purpose) {
        Proof proof = peek(token);
        if (!proof.account().equals(current.accountId()) || !proof.purpose().equals(purpose)
                || proof.sessionVersion() != current.sessionVersion()
                || proof.securityVersion() != current.state().securityVersion()) throw invalid();
        if ("LOGIN".equals(purpose) && !Long.valueOf(policies.lockLogin(current.accountId(), false)).equals(proof.loginGeneration()))
            throw invalid();
        return proof;
    }
    public void consume(String token, Proof proof) {
        if (!Long.valueOf(1).equals(valkey.execute(CONSUME, List.of(key(token), slot(proof)), json.writeValueAsString(proof))))
            throw invalid();
    }
    public void cancel(UUID owner, String token) {
        Proof proof = peek(token);
        if (!proof.account().equals(owner)) throw invalid();
        consume(token, proof);
    }
    private static String token() {
        byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static void validateToken(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw invalid();
    }
    private static String key(String token) { return PREFIX + TokenDigests.digest(token); }
    private static String slot(Proof proof) { return PREFIX + "slot:" + proof.account() + ":" + proof.purpose(); }
    private void discard(String token, Proof proof) {
        try { valkey.execute(CONSUME, List.of(key(token), slot(proof)), json.writeValueAsString(proof)); }
        catch (RuntimeException unavailable) {
            org.slf4j.LoggerFactory.getLogger(SecurityProofs.class).warn(
                    logs.resolve("iam.message.log.proof-cleanup"));
        }
    }
    private static ApiException invalid() { return new ApiException(SecurityError.PROOF_INVALID); }
}
