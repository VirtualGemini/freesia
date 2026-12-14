package com.freesia.system.iam.internal.authorization.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.api.FileAuthority;
import com.freesia.system.iam.internal.account.query.AccountQueries;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component
final class FileAuthorization implements FileAuthority {
    private final AuthorizationQueries queries;
    private final AccountQueries accounts;
    private final Sessions sessions;
    FileAuthorization(AuthorizationQueries queries, AccountQueries accounts, Sessions sessions) {
        this.queries = queries; this.accounts = accounts; this.sessions = sessions;
    }
    @Override public void recheckAfterTransfer(String token, UUID actor) {
        sessions.recheckAfterTransfer(token, actor);
    }
    @Override public UUID activeOrganization(UUID actor) {
        if (!accounts.active(actor)) throw new ApiException(CommonErrorCode.FORBIDDEN);
        return queries.rights(actor).organizationId();
    }

    @Override public Scope require(UUID actor, String permission) {
        var rights = queries.rights(actor);
        var range = rights.use().get(permission);
        if (range == null || permission.equals("system:file:upload") && !range.allows(actor, actor, rights.organizationId())) {
            throw new ApiException(CommonErrorCode.FORBIDDEN);
        }
        return new Scope(actor, rights.organizationId(), range.all(), range.self(), range.organizationIds());
    }
}
