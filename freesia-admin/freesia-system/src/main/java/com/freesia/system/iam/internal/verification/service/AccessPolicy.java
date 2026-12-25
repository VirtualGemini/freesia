package com.freesia.system.iam.internal.verification.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.verification.mapper.VerificationWrites;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
public class AccessPolicy {
    public static final String READ = "settings:access-control:query";
    public static final String CHANGE = "settings:access-control:forgot-password";
    public static final String PASSWORD = "settings:access-control:password-login";
    public static final String EMAIL = "settings:access-control:email-login";
    private final VerificationPolicies policies;
    private final VerificationWrites writes;
    private final ManagementActions actions;
    private final GlobalResourceAccess access;

    public AccessPolicy(VerificationPolicies policies, VerificationWrites writes, ManagementActions actions,
                        GlobalResourceAccess access) {
        this.policies = policies;
        this.writes = writes;
        this.actions = actions;
        this.access = access;
    }

    // A queued reader must see any revocation committed while it waited for the shared lock.
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public VerificationPolicies.AccessSettings configured(UUID actor) {
        access.stabilizeGrants();
        access.requirePermission(actor, READ);
        return policies.access();
    }

    public VerificationPolicies.AccessSettings publicAccess() { return policies.access(); }

    public boolean change(UUID actor, String permission, Boolean enabled, String trace) {
        String target = permission.substring(permission.lastIndexOf(':') + 1);
        return actions.run(actor, permission, "access-control", target, trace, () -> {
            access.requirePermission(actor, permission);
            if (enabled == null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
            int changed = switch (permission) {
                case CHANGE -> writes.setRecovery(enabled);
                case PASSWORD -> writes.setPasswordLogin(enabled);
                case EMAIL -> writes.setEmailLogin(enabled);
                default -> throw new ApiException(CommonErrorCode.BAD_REQUEST);
            };
            if (changed != 1) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            return true;
        });
    }

    public boolean enabled() {
        return policies.recoveryEnabled();
    }

    /** Hold the policy row through code reservation or password commit, never over SMTP. */
    public long lockEnabled() {
        return policies.lockRecovery();
    }
}
