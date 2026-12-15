package com.freesia.system.iam.internal.profile.query;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.account.query.AccountQueries;
import com.freesia.system.iam.internal.profile.dto.PersonalProfile;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Component
public class ProfileQueries {
    private final JdbcClient jdbc;
    private final AccountQueries accounts;
    private final SecurityQueries security;

    public ProfileQueries(JdbcClient jdbc, AccountQueries accounts, SecurityQueries security) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.security = security;
    }

    public boolean hasAvatar(UUID account, UUID file) {
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM freesia.sys_profile WHERE account_id=:account AND avatar_file_id=:file)
                """).param("account", account).param("file", file).query(Boolean.class).single();
    }

    public static List<String> tags(ResultSet row) throws SQLException {
        var array = row.getArray("tags");
        if (array == null) return List.of();
        try { return List.copyOf(Arrays.asList((String[]) array.getArray())); }
        finally { array.free(); }
    }

    public PersonalProfile detail(UUID accountId) {
        var info = accounts.current(accountId);
        var state = security.state(accountId);
        return jdbc.sql("""
                SELECT p.nickname,p.real_name,p.gender,p.address,p.introduction,p.signature,p.position,p.company,
                       ARRAY(SELECT jsonb_array_elements_text(p.tags)) tags
                FROM freesia.sys_profile p JOIN freesia.sys_account a ON a.id=p.account_id
                WHERE p.account_id=:id AND a.enabled AND NOT a.deleted
                """).param("id", accountId).query((rs, row) -> {
            return new PersonalProfile(info.accountId(), info.userName(), info.email(), info.phone(), info.avatar(),
                    info.language(), info.timeZone(), info.roles(), info.buttons(), info.organizationId(),
                    info.organizationName(), rs.getString("nickname"), rs.getString("real_name"),
                    rs.getObject("gender", Integer.class), rs.getString("address"), rs.getString("introduction"),
                    rs.getString("signature"), rs.getString("position"), rs.getString("company"), tags(rs),
                    state.securityEmail());
        }).optional().orElseThrow(() -> new ApiException(IamErrorCode.SESSION_INVALID));
    }
}
