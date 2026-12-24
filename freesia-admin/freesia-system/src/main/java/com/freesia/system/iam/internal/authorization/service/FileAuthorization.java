package com.freesia.system.iam.internal.authorization.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.api.FileAuthority;
import com.freesia.framework.security.DataRange;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.identity.query.IdentityQueries;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component
final class FileAuthorization implements FileAuthority {
    private final AuthorizationQueries queries;
    private final IdentityQueries accounts;
    private final Sessions sessions;
    FileAuthorization(AuthorizationQueries queries, IdentityQueries accounts, Sessions sessions) {
        this.queries = queries; this.accounts = accounts; this.sessions = sessions;
    }
    @Override public void recheckAfterTransfer(String token, UUID actor) {
        sessions.recheckAfterTransfer(token, actor);
    }
    @Override public UUID activeOrganization(UUID actor) {
        if (!accounts.active(actor)) throw new ApiException(CommonErrorCode.FORBIDDEN);
        return queries.organizationOf(actor);
    }

    @Override public Scope require(UUID actor, String permission) {
        queries.require(actor, permission);
        return new Scope(queries.organizationOf(actor), DataRange.global(actor));
    }
}
