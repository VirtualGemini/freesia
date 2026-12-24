package com.freesia.system.iam.internal.authorization.service;

import com.freesia.framework.data.TransactionLock;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public final class GlobalAccess implements GlobalResourceAccess {
    private static final TransactionLock GRANTS = new TransactionLock(1);
    private final AuthorizationQueries rights;
    private final JdbcClient jdbc;

    public GlobalAccess(AuthorizationQueries rights, JdbcClient jdbc) {
        this.rights = rights;
        this.jdbc = jdbc;
    }

    @Override public void requirePermission(UUID account, String permission) {
        rights.require(account, permission);
    }

    @Override public void stabilizeGrants() {
        GRANTS.shared(jdbc);
    }

    @Override public void lockGrantChanges() {
        GRANTS.exclusive(jdbc);
    }
}
