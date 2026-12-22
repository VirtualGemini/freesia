package com.freesia.system.iam.internal.verification.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.verification.dto.PolicyChange;
import com.freesia.system.iam.internal.verification.mapper.VerificationWrites;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component
public class ChangeVerificationPolicy {
    private final ManagementActions actions;
    private final GlobalResourceAccess access;
    private final VerificationWrites writes;
    public ChangeVerificationPolicy(ManagementActions actions, GlobalResourceAccess access, VerificationWrites writes) {
        this.actions = actions; this.access = access; this.writes = writes;
    }
    public boolean changeIp(UUID actor, com.freesia.system.iam.internal.verification.dto.IpPolicyChange input, String trace) {
        return actions.run(actor, "system:verification:update", "verification", "source-ip", trace, () -> {
            access.requirePermission(actor, "system:verification:update");
            input.validate();
            writes.updateIp(input);
            return true;
        });
    }
    public boolean change(UUID actor, String scene, PolicyChange input, String trace) {
        return actions.run(actor, "system:verification:update", "verification", scene, trace, () -> {
            access.requirePermission(actor, "system:verification:update");
            input.validate();
            if ("email-code".equals(scene) && (input.windowSeconds() != 300 || input.recoverySeconds() != 60))
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
            if (writes.update(scene, input) != 1) throw new ApiException(CommonErrorCode.BAD_REQUEST);
            return true;
        });
    }
}
