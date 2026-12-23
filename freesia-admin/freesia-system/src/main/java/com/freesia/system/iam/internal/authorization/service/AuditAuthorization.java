package com.freesia.system.iam.internal.authorization.service;

import com.freesia.framework.security.DataRange;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.iam.internal.account.query.AccountQueries;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
final class AuditAuthorization implements AuditAuthority {
    private final AuthorizationQueries rights;
    private final AccountQueries accounts;

    AuditAuthorization(AuthorizationQueries rights, AccountQueries accounts) {
        this.rights = rights;
        this.accounts = accounts;
    }

    @Override public DataRange require(UUID actor, String permission) {
        rights.require(actor, permission);
        return DataRange.global(actor);
    }

    @Override public Optional<String> timeZone(UUID accountId) {
        return accounts.timeZone(accountId);
    }

    @Override public Subject snapshot(UUID accountId) {
        return accounts.identity(accountId).map(identity -> identity.subject(accountId, null))
                .orElse(new Subject(accountId, null, null, null));
    }
}
