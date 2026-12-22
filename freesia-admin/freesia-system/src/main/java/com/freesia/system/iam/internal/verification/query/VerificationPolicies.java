package com.freesia.system.iam.internal.verification.query;

import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.verification.dto.VerificationPolicy;
import com.freesia.system.iam.internal.verification.dto.IpPolicy;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

@Component
public class VerificationPolicies {
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    public VerificationPolicies(JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(transactions);
    }
    public record AccessSettings(boolean forgotPasswordEnabled, boolean passwordLoginEnabled, boolean emailLoginEnabled) {}

    public AccessSettings access() {
        return jdbc.sql("""
                SELECT forgot_password_enabled,password_login_enabled,email_login_enabled
                FROM freesia.sys_access_control WHERE scope_key='global'
                """).query((rs, n) -> new AccessSettings(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3))).single();
    }

    /** Serialize issuance and final activation with shutdown. Only the original admin can still use password + MFA. */
    public long lockLogin(UUID account, boolean emailCode) {
        var version = emailCode ? jdbc.sql("""
                SELECT email_generation FROM freesia.sys_access_control
                WHERE scope_key='global' AND email_login_enabled FOR SHARE
                """) : jdbc.sql("""
                SELECT password_generation FROM freesia.sys_access_control
                WHERE scope_key='global' AND (password_login_enabled OR EXISTS (
                    SELECT 1 FROM freesia.sys_bootstrap WHERE purpose='first-super' AND account_id=:account)) FOR SHARE
                """).param("account", account);
        return version.query(Long.class).optional().orElseThrow(() -> new ApiException(
                SecurityError.LOGIN_DISABLED));
    }

    public boolean recoveryEnabled() {
        return jdbc.sql("SELECT forgot_password_enabled FROM freesia.sys_access_control WHERE scope_key='global'")
                .query(Boolean.class).single();
    }

    public long lockRecovery() {
        return jdbc.sql("""
                SELECT recovery_generation FROM freesia.sys_access_control
                WHERE scope_key='global' AND forgot_password_enabled FOR SHARE
                """).query(Long.class).optional().orElseThrow(() -> new ApiException(
                        com.freesia.system.iam.internal.security.dto.SecurityError.RECOVERY_DISABLED));
    }

    public record Snapshot(VerificationPolicy policy, String changes) {}
    /** Keep a decision and its rule read on one side of a concurrent configuration commit. */
    public <T> T withPolicy(String scene, Function<Snapshot, T> decision) {
        return transaction.execute(status -> decision.apply(jdbc.sql("""
                        SELECT scene,max_failures,window_seconds,pause_seconds,version,changes::text
                        FROM freesia.sys_verification_policy WHERE scene=:scene FOR SHARE
                        """).param("scene", scene).query((rs, n) -> new Snapshot(
                        new VerificationPolicy(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getLong(5)),
                        rs.getString(6)))
                .optional().orElseThrow(() -> new ApiException(CommonErrorCode.BAD_REQUEST))));
    }
    public <T> T withIp(Function<IpPolicy, T> decision) {
        return transaction.execute(status -> decision.apply(jdbc.sql("""
                        SELECT max_requests,window_seconds,version FROM freesia.sys_login_ip_policy
                        WHERE scope_key='global' FOR SHARE
                        """).query((rs, n) -> new IpPolicy(rs.getObject(1, Integer.class), rs.getInt(2), rs.getLong(3))).single()));
    }
    public List<VerificationPolicy> all() {
        return jdbc.sql("SELECT scene,max_failures,window_seconds,pause_seconds,version FROM freesia.sys_verification_policy ORDER BY scene")
                .query((rs, n) -> new VerificationPolicy(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getLong(5))).list();
    }
    public IpPolicy ip() {
        return jdbc.sql("SELECT max_requests,window_seconds,version FROM freesia.sys_login_ip_policy WHERE scope_key='global'")
                .query((rs, n) -> new IpPolicy(
                        rs.getObject(1, Integer.class), rs.getInt(2), rs.getLong(3))).single();
    }
    public VerificationPolicy get(String scene) {
        return jdbc.sql("SELECT scene,max_failures,window_seconds,pause_seconds,version FROM freesia.sys_verification_policy WHERE scene=:scene")
                .param("scene", scene).query((rs, n) -> new VerificationPolicy(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getLong(5)))
                .optional().orElseThrow(() -> new ApiException(CommonErrorCode.BAD_REQUEST));
    }
}
