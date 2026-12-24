package com.freesia.system.iam.internal.profile.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.file.api.AvatarFiles;
import com.freesia.system.iam.internal.account.mapper.AccountWrites;
import com.freesia.system.iam.internal.account.query.AccountQueries;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.identity.query.IdentityQueries;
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
    private static final String EDIT = "system:account:update";
    private final ManagementActions actions;
    private final AccountWrites accountWrites;
    private final Sessions sessions;
    private final IdentityQueries accounts;
    private final AuthorizationQueries permissions;
    private final GlobalResourceAccess access;
    private final ProfileWrites writes;
    private final AvatarFiles files;
    private final ProfileQueries profiles;
    private final TransactionTemplate tx;

    PersonalAvatars(Sessions sessions, IdentityQueries accounts, AuthorizationQueries permissions, GlobalResourceAccess access,
                    ProfileWrites writes, AvatarFiles files, ProfileQueries profiles, PlatformTransactionManager manager,
                    ManagementActions actions, AccountWrites accountWrites) {
        this.actions = actions;
        this.accountWrites = accountWrites;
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
    public String replace(String token, UUID target, InputStream png, long size, String trace) {
        UUID actor = sessions.authenticate(token);
        var audit = actions.audit(actor, EDIT, "account", trace);
        try {
            // Do not hold the grants lock while transferring the image.
            tx.executeWithoutResult(status -> {
                access.lockGrants(false);
                permissions.account(actor, EDIT, target);
            });
            UUID saved = files.saveAvatar(actor, png, size, file -> {
                // Registration holds the management lock. Recheck both the session and the
                // target's current scope before committing the binding and both audit records.
                accounts.lock(actor);
                sessions.recheckAfterTransfer(token, actor);
                permissions.account(actor, EDIT, target);
                if (accountWrites.touch(target) != 1 || writes.bindAvatar(target, file) != 1) {
                    throw new ApiException(CommonErrorCode.NOT_FOUND);
                }
                audit.succeeded(target.toString());
            });
            return AccountQueries.avatar(target, saved);
        } catch (RuntimeException failure) {
            if (!files.unconfirmed(failure)) audit.failed(target.toString(), failure);
            throw failure;
        }
    }

    public InputStream read(String token, UUID account, UUID file) {
        UUID actor = sessions.authenticate(token);
        tx.executeWithoutResult(status -> {
            access.lockGrants(false);
            if (!actor.equals(account)) permissions.account(actor, "system:account:query", account);
            if (!profiles.hasAvatar(account, file)) throw new ApiException(CommonErrorCode.NOT_FOUND);
        });
        return files.openAvatar(file);
    }
}
