package com.freesia.system;

import com.freesia.system.brand.api.ProductNames;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.template.dto.MailTemplate;
import com.freesia.system.notification.internal.template.query.BuiltinTemplates;
import com.freesia.system.notification.internal.template.query.TemplateQueries;
import com.freesia.system.notification.internal.template.service.MailTemplates;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatabaseRecoveryTest {
    private static final ProductNames PRODUCTS = () -> new ProductNames.Snapshot("Freesia", "Freesia");

    @ParameterizedTest
    @ValueSource(strings = {"zh", "en"})
    void backupRestoresDataAndMigrationHistoryWithoutReinitializing(String language) throws Exception {
        var source = TestInfrastructure.isolated();
        String released = "classpath:db/migration/" + language;
        var baseline = runner(source, released);
        assertThat(baseline.migrate().migrationsExecuted).isOne();
        var catalog = new BuiltinTemplates(baseline, PRODUCTS).all();
        Map<String, String> expected;
        try (var connection = new SingleConnectionDataSource(source.connect(), true)) {
            var original = JdbcClient.create(connection);
            populate(original, language);
            expected = snapshot(original);
        }

        var restored = source.restoredCopy();
        var restart = runner(restored, released);
        restart.validate();
        assertThat(restart.migrate().migrationsExecuted).isZero();
        try (var connection = new SingleConnectionDataSource(restored.connect(), true)) {
            var db = JdbcClient.create(connection);
            assertThat(snapshot(db)).isEqualTo(expected);
            PermissionContract.verifyInstallation(db, language);
            verifyCatalog(db, restart, catalog, language);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"zh", "en"})
    void existingDataSurvivesRejectedHistoryFailedDdlAndAnAppendOnlyUpgrade(
            String language, @TempDir Path scripts) throws Exception {
        var env = TestInfrastructure.isolated();
        String released = "classpath:db/migration/" + language;
        var baseline = runner(env, released);
        baseline.migrate();
        var catalog = new BuiltinTemplates(baseline, PRODUCTS).all();
        try (var connection = new SingleConnectionDataSource(env.connect(), true)) {
            var db = JdbcClient.create(connection);
            populate(db, language);
            var expected = snapshot(db);

            // Rehearsal scripts exist only under JUnit's temporary directory, never in db/migration.
            String index = "CREATE INDEX rehearsal_upload_time ON freesia.sys_file(uploaded_at);";
            var v2 = scripts.resolve("V2__rehearse_upgrade.sql");
            Files.writeString(v2, index);
            var changed = scripts.resolve("V1__create_product_schema.sql");
            Files.writeString(changed, "SELECT 1;");
            String rehearsal = "filesystem:" + scripts;
            assertThatThrownBy(() -> runner(env, rehearsal).migrate()).isInstanceOf(FlywayException.class)
                    .hasMessageContaining("checksum mismatch");
            assertUnchanged(db, expected);
            Files.delete(changed);

            Files.writeString(v2, index + "\n" + """
                    UPDATE freesia.sys_profile SET nickname='not committed';
                    SELECT 1 / 0;
                    """);
            assertThatThrownBy(() -> runner(env, released, rehearsal).migrate()).isInstanceOf(FlywayException.class)
                    .rootCause().isInstanceOfSatisfying(SQLException.class, error ->
                            assertThat(error.getSQLState()).as("division by zero").isEqualTo("22012"));
            assertUnchanged(db, expected);
            baseline.validate();

            // Only a rolled-back, never-applied migration may be corrected and retried.
            Files.writeString(v2, index);
            var upgrade = runner(env, released, rehearsal);
            assertThat(upgrade.migrate().migrationsExecuted).isOne();
            assertThat(indexExists(db)).isTrue();
            assertThat(db.sql("SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank")
                    .query(String.class).list()).containsExactly("1", "2");
            assertThat(runner(env, released, rehearsal).migrate().migrationsExecuted).isZero();
            expected.remove("public.flyway_schema_history");
            assertThat(snapshot(db)).containsAllEntriesOf(expected);
            PermissionContract.verifyInstallation(db, language);
            verifyCatalog(db, upgrade, catalog, language);
        }
    }

    private static void verifyCatalog(JdbcClient db, Flyway flyway, Collection<MailTemplate> expected, String language) {
        // Built-ins live in resources. Their timestamps come from V1, not the latest migration or restart.
        var catalog = new BuiltinTemplates(flyway, PRODUCTS);
        assertThat(catalog.all()).containsExactlyInAnyOrderElementsOf(expected);
        for (var purpose : MailPurpose.values()) {
            if (!purpose.isTemplate()) continue;
            for (String locale : List.of("zh", "en")) {
                var template = catalog.get(purpose, locale);
                var preview = MailTemplates.preview(purpose, locale, template.subject(), template.content());
                assertThat(preview.text()).as("%s/%s", purpose, locale).contains("User").doesNotContain("{{");
                assertThat(preview.html()).doesNotContain("{{");
            }
        }
        var queries = new TemplateQueries(db, catalog);
        var custom = queries.enabled(MailPurpose.LOGIN_CODE, language).orElseThrow();
        assertThat(queries.get(custom.id()).layerNames()).containsExactly("验证码");
        assertThat(queries.enabled(MailPurpose.LOGIN_CODE, language.equals("zh") ? "en" : "zh")).isEmpty();
    }

    private static boolean indexExists(JdbcClient jdbc) {
        return jdbc.sql("SELECT to_regclass('freesia.rehearsal_upload_time') IS NOT NULL").query(Boolean.class).single();
    }

    private static void assertUnchanged(JdbcClient db, Map<String, String> expected) {
        assertThat(indexExists(db)).isFalse();
        assertThat(snapshot(db)).isEqualTo(expected);
    }

    private static Flyway runner(TestInfrastructure env, String... locations) {
        return Flyway.configure().dataSource(env.url(), env.username(), env.password())
                .defaultSchema("public").locations(locations).failOnMissingLocations(true).load();
    }

    private static void populate(JdbcClient jdbc, String language) {
        jdbc.sql("""
                INSERT INTO freesia.sys_account(username,organization_id,password_hash)
                SELECT 'fixture-account',id,'$argon2id$fixture' FROM freesia.sys_organization WHERE is_root
                """).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_profile(account_id,nickname,tags)
                SELECT id,'恢复 / Restore','["测试","fixture"]' FROM freesia.sys_account
                """).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_account_role(account_id,role_id)
                SELECT a.id,r.id FROM freesia.sys_account a CROSS JOIN freesia.sys_role r WHERE r.role_code='R_SUPER'
                """).update();
        jdbc.sql("""
                UPDATE freesia.sys_bootstrap SET account_id=(SELECT id FROM freesia.sys_account), completed_at=now()
                WHERE purpose='first-super'
                """).update();
        jdbc.sql("""
                INSERT INTO freesia.mail_template(name,purpose,language,subject,content,layer_names,enabled,creator_id,creator_name)
                SELECT 'Fixture','LOGIN_CODE',:language,'Sign in','<p>{{code}} / {{validityMinutes}}</p>',
                       '["验证码"]',true,id,username FROM freesia.sys_account
                """).param("language", language).update();
        jdbc.sql("""
                WITH object AS (
                    INSERT INTO freesia.sys_file_object(revision_id,purpose,state,size_bytes,content_type)
                    SELECT r.id,'FILE','READY',4,'application/octet-stream'
                    FROM freesia.sys_file_config_revision r JOIN freesia.sys_file_config c ON c.id=r.config_id
                    WHERE c.storage=1 RETURNING id
                ), chunks AS (
                    INSERT INTO freesia.sys_file_content(object_id,chunk_no,content)
                    SELECT id,0,decode('00ff8001','hex') FROM object
                )
                INSERT INTO freesia.sys_file(object_id,name,uploader_id)
                SELECT object.id,'fixture.bin',a.id FROM object CROSS JOIN freesia.sys_account a
                """).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_operation_log(actor_id,action,result,outcome_code,occurred_at)
                SELECT id,'system:file:upload',1,'OK',now() FROM freesia.sys_account
                """).update();
    }

    // Compare every fixture row including UUIDs, timestamps, JSON and binary chunks; never print row contents.
    private static Map<String, String> snapshot(JdbcClient jdbc) {
        var tables = jdbc.sql("""
                SELECT schemaname || '.' || tablename FROM pg_tables
                WHERE schemaname='freesia' OR (schemaname='public' AND tablename='flyway_schema_history')
                """).query(String.class).list();
        var result = new TreeMap<String, String>();
        for (String table : tables) {
            assertThat(table).matches("(freesia|public)\\.[a-z_]+");
            result.put(table, jdbc.sql("""
                    SELECT encode(sha256(convert_to(coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t))::text,'[]'),
                                                    'UTF8')), 'hex') FROM %s t
                    """.formatted(table)).query(String.class).single());
        }
        return result;
    }
}
