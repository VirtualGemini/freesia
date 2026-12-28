package com.freesia.system;

import com.mybatisflex.annotation.Table;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class TableOwnershipTest {
    private static final Map<String, Set<String>> TABLES = Map.of(
            "iam", Set.of("sys_organization", "sys_account", "sys_profile", "sys_account_security",
                    "sys_totp_recovery_code", "sys_totp_used_step", "sys_security_recovery_audit", "sys_role",
                    "sys_account_role", "sys_menu", "sys_role_menu_permission", "sys_role_scope_organization",
                    "sys_access_control", "sys_verification_policy", "sys_login_ip_policy", "sys_bootstrap"),
            "audit", Set.of("sys_login_log", "sys_operation_log", "sys_api_log", "sys_log_policy",
                    "sys_log_archive", "sys_log_volume", "sys_log_coverage"),
            "brand", Set.of("sys_brand"),
            "file", Set.of("sys_brand_image", "sys_file", "sys_file_config", "sys_file_access", "sys_file_config_revision",
                    "sys_file_object", "sys_file_direct", "sys_file_content"),
            "notification", Set.of("mail_group", "mail_account", "mail_health", "mail_template",
                    "mail_message", "mail_target", "mail_attempt", "mail_attempt_target"));

    private static Map<String, String> owners() {
        var owners = new HashMap<String, String>();
        TABLES.forEach((module, tables) -> tables.forEach(table ->
                assertThat(owners.put(table, module)).as("duplicate owner for %s", table).isNull()));
        return owners;
    }

    private record ForeignKey(String from, String to, boolean localTarget) {}

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void eachInstalledTableAndItsForeignKeysStayWithinOneModule(String language) {
        var database = TestInfrastructure.isolated();
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        Flyway.configure().dataSource(source).defaultSchema("public").locations("classpath:db/migration/" + language)
                .load().migrate();
        var db = JdbcClient.create(source);
        var owners = owners();
        assertThat(db.sql("SELECT tablename FROM pg_tables WHERE schemaname='freesia'").query(String.class).list())
                .containsExactlyInAnyOrderElementsOf(owners.keySet());
        db.sql("""
                SELECT src.relname, dst.relname, dst.relnamespace = 'freesia'::regnamespace AS local_target
                FROM pg_constraint fk JOIN pg_class src ON src.oid = fk.conrelid
                JOIN pg_class dst ON dst.oid = fk.confrelid
                WHERE fk.contype = 'f' AND src.relnamespace = 'freesia'::regnamespace
                """).query((rs, row) -> new ForeignKey(rs.getString(1), rs.getString(2), rs.getBoolean("local_target")))
                .list().forEach(key -> {
                    assertThat(key.localTarget()).as("foreign schema: %s", key).isTrue();
                    assertThat(owners.get(key.to())).as("foreign key: %s", key).isEqualTo(owners.get(key.from()));
                });
    }

    @Test
    void sqlLiteralsAndTableMappingsOnlyNameOwnedTables() throws IOException {
        var owners = owners();
        var names = Pattern.compile("(?i)(?:\\bfreesia\"?\\s*\\.\\s*|\\b(?:from|join|into|update|table|truncate)\\s+)"
                + "\"?(" + String.join("|", owners.keySet()) + ")\\b");
        var violations = new TreeSet<String>();
        var reader = ClassFile.of();
        for (var type : ProductionClasses.production) {
            String name = type.getName();
            if (type.isAnnotatedWith(Table.class)) {
                checkOwner(owners, name, type.getAnnotationOfType(Table.class).value(), violations);
            }
            // Includes SQL in text blocks and MyBatis annotations, but not comments or audit target names.
            try (var file = getClass().getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
                for (var entry : reader.parse(file.readAllBytes()).constantPool()) {
                    if (!(entry instanceof Utf8Entry text)) continue;
                    var matches = names.matcher(text);
                    while (matches.find()) checkOwner(owners, name, matches.group(1).toLowerCase(Locale.ROOT), violations);
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    private static void checkOwner(Map<String, String> owners, String type, String table, Set<String> violations) {
        String owner = owners.get(table);
        if (owner == null || !type.startsWith("com.freesia.system." + owner + ".")) {
            violations.add(type + " -> " + table + " (owned by " + owner + ")");
        }
    }
}
