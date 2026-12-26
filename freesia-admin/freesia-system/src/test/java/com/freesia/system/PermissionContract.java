package com.freesia.system;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/** Shared test fixture only: component, permission prefix, then the actions on that page. */
public final class PermissionContract {
    private PermissionContract() {}

    static Map<String, String> pagesByButton() throws IOException {
        var pages = new TreeMap<String, String>();
        try (var input = PermissionContract.class.getResourceAsStream("/permission-contract.txt");
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line : reader.lines().toList()) {
                var fields = line.split(" ");
                assertThat(fields).as(line).hasSizeGreaterThanOrEqualTo(3);
                assertThat(fields[2]).as(line).isEqualTo("query");
                for (int i = 2; i < fields.length; i++) {
                    var mark = fields[1] + ":" + fields[i];
                    assertThat(pages.put(mark, fields[0])).as("duplicate button %s", mark).isNull();
                }
            }
        }
        return pages;
    }

    public static void verifyInstallation(JdbcClient jdbc, String language) throws IOException {
        // Navigation metadata is not an executable action, nor does it replace a query grant.
        assertThat(jdbc.sql("""
                SELECT name || ':' || auth_mark FROM freesia.sys_menu
                WHERE menu_type='menu' AND auth_mark IS NOT NULL
                """).query(String.class).list()).as("%s menu marks", language)
                .containsExactly("Organization:system:organization:view");

        var installed = new TreeMap<String, String>();
        jdbc.sql("""
                SELECT b.auth_mark, p.component FROM freesia.sys_menu b
                LEFT JOIN freesia.sys_menu p ON p.id=b.parent_id AND p.menu_type='menu'
                    AND p.enabled AND NOT p.deleted
                WHERE b.menu_type='button' AND b.enabled AND NOT b.deleted
                """).query((rs, row) -> {
            String mark = rs.getString("auth_mark");
            assertThat(mark).as("%s button mark", language).isNotBlank();
            String component = rs.getString("component");
            assertThat(component).as("%s parent page for %s", language, mark).isNotBlank();
            return Map.entry(mark, component);
        }).list().forEach(entry -> installed.put(entry.getKey(), entry.getValue()));
        assertThat(installed).as("%s installed buttons and parent pages", language)
                .containsExactlyInAnyOrderEntriesOf(pagesByButton());
    }
}
