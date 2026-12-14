package com.freesia.system.iam.internal.profile.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.file.api.AvatarFiles;
import com.freesia.system.iam.internal.account.query.AccountQueries;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.profile.mapper.ProfileWrites;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.iam.internal.profile.query.ProfileQueries;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.util.UUID;

@Component
public final class PersonalAvatars {
    private final Sessions sessions;
    private final AccountQueries accounts;
    private final AuthorizationQueries permissions;
    private final GlobalResourceAccess access;
    private final ProfileWrites writes;
    private final AvatarFiles files;
    private final ProfileQueries profiles;
    private final TransactionTemplate tx;

    PersonalAvatars(Sessions sessions, AccountQueries accounts, AuthorizationQueries permissions, GlobalResourceAccess access,
                    ProfileWrites writes, AvatarFiles files, ProfileQueries profiles, PlatformTransactionManager manager) {
        this.sessions = sessions; this.accounts = accounts; this.permissions = permissions; this.access = access;
        this.writes = writes; this.files = files; this.profiles = profiles; this.tx = new TransactionTemplate(manager);
    }
    public boolean available() { return files.available(); }
    public String upload(String token, InputStream png, long size) {
        UUID actor = sessions.authenticate(token);
        UUID saved = files.saveAvatar(actor, png, size, file -> {
            accounts.lock(actor);
            sessions.recheckAfterTransfer(token, actor);
            if (writes.bindAvatar(actor, file) != 1) {
                throw new ApiException(CommonErrorCode.FORBIDDEN);
            }
        });
        return AccountQueries.avatar(actor, saved);
    }
    public InputStream read(String token, UUID account, UUID file) {
        UUID actor = sessions.authenticate(token);
        tx.executeWithoutResult(status -> {
            access.lockGrants(false);
            if (!actor.equals(account)) permissions.account(actor, "system:account:query", account);
            if (!profiles.hasAvatar(account, file)) throw new ApiException(CommonErrorCode.NOT_FOUND);
        });
        return files.openAvatar(account, file);
    }
}
