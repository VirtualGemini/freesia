package com.freesia.system.iam.internal.authorization.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Component
public final class GlobalAccess implements GlobalResourceAccess {
    private final AuthorizationQueries rights;
    private final JdbcClient jdbc;

    public GlobalAccess(AuthorizationQueries rights, JdbcClient jdbc) {
        this.rights = rights;
        this.jdbc = jdbc;
    }

    @Override public void requireAllData(UUID account, String permission) {
        if (account == null || !rights.rights(account).range(permission).all()) {
            throw new ApiException(CommonErrorCode.FORBIDDEN);
        }
    }

    @Override public void lockGrants(boolean writing) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Authorization lock requires an active transaction");
        }
        String lock = writing ? " FOR UPDATE" : " FOR SHARE";
        jdbc.sql("SELECT purpose FROM freesia.sys_bootstrap WHERE purpose='first-super'" + lock)
                .query(String.class).single();
    }
}
