package com.freesia.system.iam.internal.profile.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.identity.query.IdentityQueries;
import com.freesia.system.iam.internal.profile.dto.ProfilePatch;
import com.freesia.system.iam.internal.profile.dto.ProfileUpdate;
import com.freesia.system.iam.internal.profile.mapper.ProfileWrites;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;
import java.util.UUID;

@Component
public class SaveProfile {
    private final Sessions sessions;
    private final IdentityQueries accounts;
    private final ProfileWrites writes;
    private final JsonMapper json;

    public SaveProfile(Sessions sessions, IdentityQueries accounts, ProfileWrites writes, JsonMapper json) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.writes = writes;
        this.json = json;
    }

    @Transactional
    public boolean save(String token, ProfileUpdate input) {
        var account = sessions.authenticate(token);
        accounts.lock(account);
        // A disable/reset that won the account lock must also invalidate this write.
        sessions.authenticate(token);
        if (!apply(account, input)) throw new ApiException(IamErrorCode.SESSION_INVALID);
        return true;
    }

    /** Caller has authorized and locked the account in the same transaction. */
    public boolean apply(UUID account, ProfilePatch input) {
        var tags = input.getTags().stream().filter(Objects::nonNull).map(String::trim)
                .filter(value -> !value.isEmpty()).distinct().toList();
        return writes.update(account, input, json.writeValueAsString(tags)) == 1;
    }
}
