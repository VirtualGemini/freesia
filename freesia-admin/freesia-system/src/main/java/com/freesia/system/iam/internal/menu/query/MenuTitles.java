package com.freesia.system.iam.internal.menu.query;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

public final class MenuTitles {
    private MenuTitles() {}

    public static Map<String, String> read(ResultSet row) throws SQLException {
        var titles = new LinkedHashMap<String, String>();
        for (String language : new String[]{"zh", "en"}) {
            String title = row.getString("title_" + language);
            if (title != null) titles.put(language, title);
        }
        return titles;
    }
}
