package com.freesia.system.iam.internal.account.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.internal.account.dto.RoleAssignmentInput;
import com.freesia.system.iam.internal.account.mapper.AccountRoleWrites;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.role.query.RoleManagementQueries;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class AssignAccountRoles {
    private final AccountRoleWrites writes;
    private final AuthorizationQueries authorization;
    private final RoleManagementQueries roles;
    private final ManagementActions actions;
    public AssignAccountRoles(AccountRoleWrites writes, AuthorizationQueries authorization,
                              RoleManagementQueries roles, ManagementActions actions) {
        this.writes=writes;this.authorization=authorization;this.roles=roles;this.actions=actions;
    }
    public boolean assign(UUID actor,UUID target,RoleAssignmentInput input,String trace) {
        return actions.run(actor,"system:account:assign-role","account",target.toString(),trace,()->{
            authorization.account(actor,"system:account:assign-role",target);
            apply(target, input, actions.creator(actor));
            return true;
        });
    }
    /** Called only inside the enclosing management transaction, including initial account creation. */
    void apply(UUID target, RoleAssignmentInput input, Creator creator) {
        if(input.addRoleIds()==null||input.removeRoleIds()==null
                ||input.addRoleIds().stream().anyMatch(Objects::isNull)||input.removeRoleIds().stream().anyMatch(Objects::isNull)) {
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        }
        Set<UUID> add=new HashSet<>(input.addRoleIds()),remove=new HashSet<>(input.removeRoleIds());
        if(add.stream().anyMatch(remove::contains))throw new ApiException(CommonErrorCode.BAD_REQUEST);
        var ids = java.util.stream.Stream.concat(add.stream(), remove.stream()).toList();
        var states = roles.assignmentStates(ids);
        for (UUID id : ids) {
            var role = states.get(id);
            if (role == null) throw new ApiException(CommonErrorCode.NOT_FOUND);
            if (role.builtIn()) throw new ApiException(CommonErrorCode.FORBIDDEN);
            if (add.contains(id) && !role.enabled()) throw new ApiException(CommonErrorCode.CONFLICT);
        }
        for(UUID role:remove)writes.unbind(target,role);
        for(UUID role:add)writes.bind(target,role,creator);
    }
}
