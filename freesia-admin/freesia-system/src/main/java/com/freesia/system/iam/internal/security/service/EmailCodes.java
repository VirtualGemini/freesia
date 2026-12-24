package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.internal.security.dto.EmailCodeResult;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.token.service.TokenDigests;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import com.freesia.system.notification.api.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Adapted from the old Lua code store. Every code is bound to one account, purpose and security generation. */
@Component
public class EmailCodes {
    private static final String RECOVERY = "PASSWORD_RESET";
    private static final String PREFIX = "freesia:iam:security-email:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            if redis.call('exists',KEYS[2])==1 then return 0 end
            redis.call('hset',KEYS[1],'digest',ARGV[1],'generation',ARGV[2],'attempts',0)
            redis.call('expire',KEYS[1],ARGV[3])
            redis.call('set',KEYS[2],ARGV[1],'EX',60)
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> VERIFY = new DefaultRedisScript<>("""
            if redis.call('exists',KEYS[1])==0 then return 0 end
            if redis.call('hget',KEYS[1],'generation')~=ARGV[2] then return 0 end
            if tonumber(redis.call('hget',KEYS[1],'attempts') or '0')>=tonumber(ARGV[3]) then
                redis.call('del',KEYS[1]) return 3
            end
            if redis.call('hget',KEYS[1],'digest')==ARGV[1] then redis.call('del',KEYS[1]) return 2 end
            local attempts=redis.call('hincrby',KEYS[1],'attempts',1)
            if attempts>=tonumber(ARGV[3]) then redis.call('del',KEYS[1]) return 3 end
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('hget',KEYS[1],'digest')==ARGV[1] then redis.call('del',KEYS[1]) end
            if redis.call('get',KEYS[2])==ARGV[1] then redis.call('del',KEYS[2]) end
            return 1
            """, Long.class);
    private final RuntimeLogMessages logs;
    private final StringRedisTemplate valkey;
    private final MailSender mail;
    private final VerificationPolicies policies;
    public EmailCodes(StringRedisTemplate valkey, MailSender mail, VerificationPolicies policies,
                      RuntimeLogMessages logs) {
        this.logs = logs;
        this.valkey = valkey; this.mail = mail; this.policies = policies;
    }
    public record Pending(UUID account, String email, String purpose, String generation, String digest,
                          String code, String language, String username, MailPurpose mailPurpose) {
        @Override public String toString() { return "PendingEmailCode[redacted]"; }
    }
    /** Called within the short account-locked transaction; SMTP only starts in deliver after it commits. */
    Pending prepare(SecurityRecord account, String email, String purpose, MailPurpose mailPurpose) {
        return prepare(account, email, purpose, mailPurpose, generation(account, purpose));
    }
    Pending prepareRecovery(SecurityRecord account, String email, long policyVersion) {
        return prepare(account, email, RECOVERY, MailPurpose.PASSWORD_RESET_CODE, recoveryGeneration(account, policyVersion));
    }
    private Pending prepare(SecurityRecord account, String email, String purpose, MailPurpose mailPurpose, String version) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Code preparation requires a short account-locked transaction");
        String code = String.format(java.util.Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        byte[] nonce = new byte[32]; RANDOM.nextBytes(nonce);
        String salt = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        String digest = salt + ":" + TokenDigests.digest(salt + ":" + account.accountId() + ":" + purpose + ":" + email + ":" + code);
        String key = key(email, purpose);
        final Long reserved;
        try { reserved = valkey.execute(RESERVE, List.of(key, key + ":sent"), digest, version,
                Long.toString(SecurityDefaults.EMAIL_CODE_LIFETIME.toSeconds())); }
        catch (RuntimeException uncertain) {
            releaseUnsent(key, digest);
            throw uncertain;
        }
        if (!Long.valueOf(1).equals(reserved)) throw new ApiException(SecurityError.CODE_TOO_SOON);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                // deliver is called only after the transaction returns successfully.
                // Even an unknown commit outcome has not crossed SMTP here.
                if (status != STATUS_COMMITTED) releaseUnsent(key, digest);
            }
        });
        return new Pending(account.accountId(), email, purpose, version, digest,
                code, account.language(), account.username(), mailPurpose);
    }
    EmailCodeResult deliver(Pending pending, MailSource source) {
        var delivery = mail.deliver(new MailRequest(pending.mailPurpose(), pending.language(), List.of(pending.email()),
                List.of(), List.of(), null, null, null, Map.of("username", pending.username(),
                "appName", SecurityDefaults.APPLICATION, "code", pending.code(),
                "validityMinutes", SecurityDefaults.EMAIL_CODE_LIFETIME.toMinutes()), List.of(), source));
        return switch (delivery.transport()) {
            case NOT_ACCEPTED -> {
                releaseUnsent(key(pending.email(), pending.purpose()), pending.digest());
                throw new ApiException(SecurityError.MAIL_REJECTED);
            }
            case UNKNOWN -> throw new ApiException(SecurityError.MAIL_UNCONFIRMED);
            case ACCEPTED -> {
                var receipt = delivery.receipt();
                yield new EmailCodeResult(receipt.id(), receipt.acceptance().name(), receipt.result().name(),
                        receipt.recordConfirmed(), receipt.auditConfirmed(), receipt.attemptCount());
            }
        };
    }
    public void verify(SecurityRecord account, String email, String purpose, String code) {
        verify(account, email, purpose, code, generation(account, purpose));
    }
    void verifyRecovery(SecurityRecord account, String email, String code, long policyVersion) {
        verify(account, email, RECOVERY, code, recoveryGeneration(account, policyVersion));
    }
    private void verify(SecurityRecord account, String email, String purpose, String code, String version) {
        String key = key(email, purpose);
        Object saved = valkey.opsForHash().get(key, "digest");
        if (!(saved instanceof String stored) || !stored.contains(":")) throw new ApiException(SecurityError.CODE_EXHAUSTED);
        String salt = stored.substring(0, stored.indexOf(':'));
        // A malformed attempt is still an attempt, including null/empty/overlong input.
        String candidate = code != null && code.matches("[0-9]{6}")
                ? salt + ":" + TokenDigests.digest(salt + ":" + account.accountId() + ":" + purpose + ":" + email + ":" + code)
                : "invalid-format";
        Long result = policies.withPolicy("email-code", snapshot -> valkey.execute(
                VERIFY, List.of(key), candidate, version, "" + snapshot.policy().maxAttempts()));
        if (Long.valueOf(2).equals(result)) return;
        if (Long.valueOf(0).equals(result) || Long.valueOf(3).equals(result)) throw new ApiException(SecurityError.CODE_EXHAUSTED);
        throw new ApiException(SecurityError.VERIFICATION_FAILED);
    }
    String notify(SecurityRecord account, String email, MailPurpose purpose, MailSource source) {
        return notify(account.username(), account.language(), email, purpose, source);
    }
    String notify(String username, String language, String email, MailPurpose purpose, MailSource source) {
        if (email == null) return "NOT_REQUIRED";
        var delivery = mail.deliver(new MailRequest(purpose, language, List.of(email), List.of(), List.of(),
                null, null, null, Map.of("username", username, "appName", SecurityDefaults.APPLICATION), List.of(), source));
        if (delivery.receipt() != null) return delivery.receipt().result().name();
        String outcome = switch (delivery.failure()) {
            case REJECTED, ADMISSION_UNCONFIRMED -> "NOT_ATTEMPTED";
            case UNKNOWN -> "UNCONFIRMED";
        };
        org.slf4j.LoggerFactory.getLogger(EmailCodes.class).warn(logs.resolve("iam.message.log.notice-failed",
                purpose, outcome, delivery.failure()));
        return outcome;
    }
    private String generation(SecurityRecord account, String purpose) {
        return switch (purpose) {
            case "DIRECT_LOGIN", "LOGIN" -> generation(account) + ":" +
                    policies.lockLogin(account.accountId(), "DIRECT_LOGIN".equals(purpose));
            default -> generation(account);
        };
    }
    private static String recoveryGeneration(SecurityRecord account, long policyVersion) {
        return generation(account) + ":" + policyVersion;
    }
    private static String generation(SecurityRecord record) {
        return record.accountId() + ":" + record.sessionVersion() + ":" + record.state().securityVersion();
    }
    private void releaseUnsent(String key, String digest) {
        try { valkey.execute(RELEASE, List.of(key, key + ":sent"), digest); }
        catch (RuntimeException unavailable) {
            org.slf4j.LoggerFactory.getLogger(EmailCodes.class).warn(
                    logs.resolve("iam.message.log.unsent-code-cleanup"));
        }
    }
    private static String key(String email, String purpose) { return PREFIX + TokenDigests.digest(purpose + "\0" + email); }
}
