package com.freesia.system;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseRecoveryTest {
    @ParameterizedTest
    @ValueSource(strings = {"zh", "en"})
    void backupRestoresDataAndMigrationHistoryWithoutReinitializing(String language) throws Exception {
        var source = TestInfrastructure.isolated();
        var baseline = migrateWith(source, language);
        assertThat(baseline.migrate().migrationsExecuted).isOne();
        Map<String, String> expected;
        try (var connection = new SingleConnectionDataSource(source.connect(), true)) {
            var original = JdbcClient.create(connection);
            populate(original, language);
            expected = snapshot(original);
        }

        var restored = source.restoredCopy();
        var restart = migrateWith(restored, language);
        restart.validate();
        assertThat(restart.migrate().migrationsExecuted).isZero();
        try (var connection = new SingleConnectionDataSource(restored.connect(), true)) {
            var db = JdbcClient.create(connection);
            assertThat(snapshot(db)).isEqualTo(expected);
            PermissionContract.verifyInstallation(db, language);
        }
    }

    private static Flyway migrateWith(TestInfrastructure env, String language) {
        return Flyway.configure().dataSource(env.url(), env.username(), env.password())
                .defaultSchema("public").locations("classpath:db/migration/" + language)
                .failOnMissingLocations(true).load();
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
