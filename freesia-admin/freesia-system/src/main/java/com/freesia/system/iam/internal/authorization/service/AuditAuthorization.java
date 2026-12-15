package com.freesia.system.iam.internal.authorization.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.iam.internal.account.query.AccountQueries;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
final class AuditAuthorization implements AuditAuthority {
    private final AuthorizationQueries rights;
    private final AccountQueries accounts;

    AuditAuthorization(AuthorizationQueries rights, AccountQueries accounts) {
        this.rights = rights;
        this.accounts = accounts;
    }

    @Override public Scope require(UUID actor, String permission) {
        var range = rights.rights(actor).use().get(permission);
        if (range == null) throw new ApiException(CommonErrorCode.FORBIDDEN);
        return new Scope(actor, range.all(), range.self(), range.organizationIds());
    }

    @Override public Subject snapshot(UUID accountId) {
        return accounts.identity(accountId).map(identity -> identity.subject(accountId, null))
                .orElse(new Subject(accountId, null, null, null));
    }
}
