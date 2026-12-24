package com.freesia.system.iam.internal.profile.query;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Shared projections for account management and personal profile reads. */
public final class ProfileFields {
    private ProfileFields() {}

    public static String avatar(UUID account, UUID file) {
        return file == null ? null : "/api/account/avatar/" + account + "/" + file;
    }

    public static List<String> tags(ResultSet row) throws SQLException {
        var array = row.getArray("tags");
        if (array == null) return List.of();
        try { return List.copyOf(Arrays.asList((String[]) array.getArray())); }
        finally { array.free(); }
    }
}
