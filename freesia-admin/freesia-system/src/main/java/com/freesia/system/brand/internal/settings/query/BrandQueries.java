package com.freesia.system.brand.internal.settings.query;

import com.freesia.system.brand.api.ProductNames;
import com.freesia.system.brand.internal.settings.dto.BrandSettings;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

@Component
public final class BrandQueries implements ProductNames {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    public BrandQueries(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public BrandSettings current() {
        // Earlier drafts could store custom login artwork. Do not expose retired fields.
        return jdbc.sql("""
                SELECT revision, settings - 'illustration' - 'darkIllustration' - 'showIllustration'
                FROM freesia.sys_brand WHERE scope_key='global'
                """)
                .query((rs, n) -> new BrandSettings(rs.getInt(1),
                        json.readValue(rs.getString(2), new TypeReference<Map<String, String>>() {}))).single();
    }

    public String forLanguage(String language) { return current().product(language); }
}
