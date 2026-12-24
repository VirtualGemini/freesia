package com.freesia.system.iam.internal.account.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.account.query.AccountLifecycleQueries;
import com.freesia.system.iam.internal.authorization.service.ManagementActions;
import com.freesia.system.iam.internal.security.dto.ManagedEmail;
import com.freesia.system.iam.internal.security.dto.ManagedEmailResult;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.security.service.SecurityEmails;
import com.freesia.system.iam.internal.security.service.SecurityNotices;
import com.freesia.system.iam.internal.session.service.Sessions;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Component
public class ManageSecurityEmail {
    private static final String PERMISSION = "system:account:manage-security-email";
    private final ManagementActions actions;
    private final AccountLifecycleQueries accounts;
    private final SecurityQueries queries;
    private final SecurityWrites writes;
    private final Sessions sessions;
    private final SecurityNotices notices;

    public ManageSecurityEmail(ManagementActions actions, AccountLifecycleQueries accounts, SecurityQueries queries,
                               SecurityWrites writes, Sessions sessions, SecurityNotices notices) {
        this.actions = actions;
        this.accounts = accounts;
        this.queries = queries;
        this.writes = writes;
        this.sessions = sessions;
        this.notices = notices;
    }

    private record Outcome(boolean changed, String username, ManagedEmail previous) {}

    public ManagedEmailResult change(UUID target, String input, long version, MailSource source) {
        var actor = source.actorId();
        var result = actions.run(actor, PERMISSION, "account", target.toString(), source.traceId(), () -> {
            var account = accounts.lock(actor, PERMISSION, List.of(target)).getFirst();
            var before = queries.managedEmail(target);
            if (version != before.version()) throw new ApiException(SecurityError.STATE_CHANGED);
            String email = input == null ? null : SecurityEmails.bindingEmail(input);
            if (Objects.equals(email, before.email())) return new Outcome(false, account.username(), before);

            writes.ensure(target, actions.creator(actor));
            try {
                writes.setPendingEmail(target, email);
            } catch (DuplicateKeyException taken) {
                throw new ApiException(SecurityError.EMAIL_USED);
            }
            if (before.mfa()) {
                sessions.revokeAll(target);
                writes.revokeGeneration(target);
            }
            return new Outcome(true, account.username(), before);
        });
        // Never send notices to an unverified address, or hold management locks during SMTP.
        var previous = result.previous();
        String notification = result.changed() && previous.verified()
                ? notices.notify(result.username(), previous.language(), previous.email(), MailPurpose.EMAIL_CHANGED_NOTICE, source)
                : "NOT_REQUIRED";
        return new ManagedEmailResult(result.changed(), previous.version() + (result.changed() ? 1 : 0), notification);
    }
}
