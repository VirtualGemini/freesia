package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.iam.internal.session.service.Sessions;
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
            redis.call('expire',KEYS[1],300)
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
        String digest = salt + ":" + Sessions.digest(salt + ":" + account.accountId() + ":" + purpose + ":" + email + ":" + code);
        String key = key(email, purpose);
        final Long reserved;
        try { reserved = valkey.execute(RESERVE, List.of(key, key + ":sent"), digest, version); }
        catch (RuntimeException uncertain) {
            releaseBeforeSmtp(key, digest);
            throw uncertain;
        }
        if (!Long.valueOf(1).equals(reserved)) throw new ApiException(SecurityError.CODE_TOO_SOON);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                // deliver is called only after the transaction returns successfully.
                // Even an unknown commit outcome has not crossed SMTP here.
                if (status != STATUS_COMMITTED) releaseBeforeSmtp(key, digest);
            }
        });
        return new Pending(account.accountId(), email, purpose, version, digest,
                code, account.language(), account.username(), mailPurpose);
    }
    MailResult deliver(Pending pending, MailSource source) {
        final MailResult result;
        try {
            result = mail.send(new MailRequest(pending.mailPurpose(), pending.language(), List.of(pending.email()), List.of(), List.of(),
                    null, null, null, Map.of("username", pending.username(), "appName", "Freesia",
                    "code", pending.code(), "validityMinutes", 5), List.of(), source));
        } catch (RuntimeException unknown) {
            // These public error identities are emitted before the first SMTP attempt for a code.
            // Other exceptions, including a generic 503, do not establish that boundary.
            if (beforeSending(unknown)) {
                releaseBeforeSmtp(key(pending.email(), pending.purpose()), pending.digest());
                throw new ApiException(SecurityError.MAIL_REJECTED);
            }
            throw new ApiException(SecurityError.MAIL_UNCONFIRMED);
        }
        boolean definitelyNotAccepted = result.acceptance() == MailResult.Acceptance.NOT_ACCEPTED
                || switch (result.result()) {
                    case NOT_ACCEPTED_TEMPORARY, NOT_ACCEPTED_PERMANENT, NOT_ATTEMPTED -> true;
                    default -> false;
                };
        if (definitelyNotAccepted) {
            valkey.execute(RELEASE, List.of(key(pending.email(), pending.purpose()), key(pending.email(), pending.purpose()) + ":sent"), pending.digest());
            throw new ApiException(SecurityError.MAIL_REJECTED);
        }
        if (result.result() != MailResult.Result.SMTP_ACCEPTED)
            throw new ApiException(SecurityError.MAIL_UNCONFIRMED);
        // Delivery already warns on unconfirmed records. An accepted code remains usable.
        return result;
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
                ? salt + ":" + Sessions.digest(salt + ":" + account.accountId() + ":" + purpose + ":" + email + ":" + code)
                : "invalid-format";
        Long result = policies.withPolicy("email-code", snapshot -> valkey.execute(
                VERIFY, List.of(key), candidate, version, "" + snapshot.policy().maxAttempts()));
        if (Long.valueOf(2).equals(result)) return;
        if (Long.valueOf(0).equals(result) || Long.valueOf(3).equals(result)) throw new ApiException(SecurityError.CODE_EXHAUSTED);
        throw new ApiException(SecurityError.VERIFICATION_FAILED);
    }
    private static boolean beforeSending(RuntimeException failure) {
        return failure instanceof ApiException api && List.of(
                "notification.error.invalid-input", "notification.error.template-invalid",
                "notification.error.template-content-unsafe", "notification.error.queue-full",
                "notification.error.no-account", "notification.error.secret-unavailable",
                "notification.error.not-found").contains(api.errorCode().i18nKey());
    }
    String notify(SecurityRecord account, String email, MailPurpose purpose, MailSource source) {
        return notify(account.username(), account.language(), email, purpose, source);
    }
    String notify(String username, String language, String email, MailPurpose purpose, MailSource source) {
        if (email == null) return "NOT_REQUIRED";
        try {
            var result = mail.send(new MailRequest(purpose, language, List.of(email), List.of(), List.of(),
                    null, null, null, Map.of("username", username, "appName", "Freesia"), List.of(), source));
            // send() is synchronous: use its final transport outcome, not the ledger write status.
            // The delivery service already logs a warning if recording that outcome failed.
            return result.result().name();
        } catch (RuntimeException failure) {
            // For a synchronous notification, 12010 is thrown before transport. After transport
            // the sender returns the real result, including on a failed record write.
            boolean notStarted = beforeSending(failure) || failure instanceof ApiException error
                    && error.errorCode().i18nKey().equals("notification.error.persistence-unconfirmed");
            String outcome = notStarted ? "NOT_ATTEMPTED" : "UNCONFIRMED";
            org.slf4j.LoggerFactory.getLogger(EmailCodes.class).warn(logs.resolve("iam.message.log.notice-failed",
                    purpose, outcome, failure instanceof ApiException api ? api.errorCode().i18nKey() : failure.getClass().getSimpleName()));
            return outcome;
        }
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
    private void releaseBeforeSmtp(String key, String digest) {
        try { valkey.execute(RELEASE, List.of(key, key + ":sent"), digest); }
        catch (RuntimeException unavailable) {
            org.slf4j.LoggerFactory.getLogger(EmailCodes.class).warn(
                    logs.resolve("iam.message.log.unsent-code-cleanup"));
        }
    }
    private static String key(String email, String purpose) { return PREFIX + Sessions.digest(purpose + "\0" + email); }
}
