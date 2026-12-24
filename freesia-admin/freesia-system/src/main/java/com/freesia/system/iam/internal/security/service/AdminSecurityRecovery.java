package com.freesia.system.iam.internal.security.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.internal.account.query.AccountLifecycleQueries;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.UUID;

@Component
public class AdminSecurityRecovery {
    private final ManagementActions actions;
    private final AccountLifecycleQueries accounts;
    private final SecurityWrites writes;
    private final Sessions sessions;
    public AdminSecurityRecovery(ManagementActions actions, AccountLifecycleQueries accounts, SecurityWrites writes, Sessions sessions) {
        this.actions = actions; this.accounts = accounts; this.writes = writes; this.sessions = sessions;
    }
    public boolean resetTotp(UUID actor, UUID target, String reason, boolean identityVerified, String trace) {
        return recover(actor, target, reason, identityVerified, trace, true);
    }
    public boolean disableEmail(UUID actor, UUID target, String reason, boolean identityVerified, String trace) {
        return recover(actor, target, reason, identityVerified, trace, false);
    }
    private boolean recover(UUID actor, UUID target, String reason, boolean identityVerified, String trace, boolean totp) {
        String action = totp ? "system:account:reset-totp" : "system:account:disable-email-mfa";
        return actions.run(actor, action, "account", target.toString(), trace, () -> {
            if (!identityVerified || reason == null || reason.isBlank() || reason.length() > 1000)
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
            accounts.lock(actor, action, List.of(target));
            var creator = Creator.current();
            writes.ensure(target, creator);
            if (totp) { writes.clearRecovery(target); writes.clearTotp(target); }
            else writes.emailFactor(target, false);
            sessions.revokeAll(target);
            writes.revokeGeneration(target);
            writes.recoveryAudit(actor, target, action, reason, creator);
            return true;
        });
    }
}
