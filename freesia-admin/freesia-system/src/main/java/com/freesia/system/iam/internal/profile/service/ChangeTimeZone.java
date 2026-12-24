package com.freesia.system.iam.internal.profile.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.identity.query.IdentityQueries;
import com.freesia.system.iam.internal.profile.dto.TimeZoneUpdate;
import com.freesia.system.iam.internal.profile.mapper.ProfileWrites;
import com.freesia.system.iam.internal.session.service.Sessions;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.Set;

@Component
public class ChangeTimeZone {
    private static final Set<String> REGIONS = ZoneId.getAvailableZoneIds();
    private final Sessions sessions;
    private final IdentityQueries accounts;
    private final ProfileWrites writes;

    public ChangeTimeZone(Sessions sessions, IdentityQueries accounts, ProfileWrites writes) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.writes = writes;
    }

    @Transactional
    public boolean change(String token, TimeZoneUpdate input) {
        if (!input.supplied() || input.getTimeZone() != null && !REGIONS.contains(input.getTimeZone())) {
            throw new ApiException(CommonErrorCode.BAD_REQUEST);
        }
        var account = sessions.authenticate(token);
        accounts.lock(account);
        sessions.authenticate(token);
        if (writes.changeTimeZone(account, input.getTimeZone()) != 1) {
            throw new ApiException(IamErrorCode.SESSION_INVALID);
        }
        return true;
    }
}
