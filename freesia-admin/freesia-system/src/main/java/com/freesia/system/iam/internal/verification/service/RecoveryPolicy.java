package com.freesia.system.iam.internal.verification.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.verification.mapper.VerificationWrites;
import com.freesia.system.iam.internal.verification.query.VerificationPolicies;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class RecoveryPolicy {
    public static final String READ = "settings:access-control:query";
    public static final String CHANGE = "settings:access-control:forgot-password";
    private final VerificationPolicies policies;
    private final VerificationWrites writes;
    private final ManagementActions actions;
    private final GlobalResourceAccess access;

    public RecoveryPolicy(VerificationPolicies policies, VerificationWrites writes, ManagementActions actions,
                          GlobalResourceAccess access) {
        this.policies = policies;
        this.writes = writes;
        this.actions = actions;
        this.access = access;
    }

    public boolean configured(UUID actor) {
        return actions.inspect(actor, READ, () -> {
            access.requirePermission(actor, READ);
            return policies.recoveryEnabled();
        });
    }

    public boolean change(UUID actor, Boolean enabled, String trace) {
        return actions.run(actor, CHANGE, "access-control", "forgot-password", trace, () -> {
            access.requirePermission(actor, CHANGE);
            if (enabled == null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
            if (writes.setRecovery(enabled) != 1) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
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
