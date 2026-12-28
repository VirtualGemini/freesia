package com.freesia.system.iam;

import com.freesia.system.PermissionContract;
import com.freesia.system.TestInfrastructure;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Initialization scripts are public installation artifacts, observed through real PostgreSQL. */
class LocalizedInitializationTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();

    @Test
    void bothLanguagesInstallEquivalentStructuresAndStableCodesWithLocalizedCommentsAndLabels() throws Exception {
        Map<String, List<String>> chinese = installAndInspect("zh");
        Map<String, List<String>> english = installAndInspect("en");

        assertThat(english).as("only comments, display labels and the profile language default may differ")
                .isEqualTo(chinese);
    }

    @Test
    void selectingBothAlternativesFailsInsteadOfApplyingTwoInitializationScripts() {
        var flyway = Flyway.configure().dataSource(ENV.url(), ENV.username(), ENV.password())
                .defaultSchema("public").locations("classpath:db/migration/zh", "classpath:db/migration/en").load();
        assertThatThrownBy(() -> flyway.migrate()).isInstanceOf(FlywayException.class)
                .hasMessageContaining("Found more than one migration with version 1");
    }

    @Test
    void anUnknownLanguageFailsInsteadOfSilentlySkippingInitialization() {
        var flyway = Flyway.configure().dataSource(ENV.url(), ENV.username(), ENV.password())
                .defaultSchema("public").locations("classpath:db/migration/unknown").failOnMissingLocations(true).load();
        assertThatThrownBy(() -> flyway.migrate()).isInstanceOf(FlywayException.class)
                .hasMessageContaining("db/migration/unknown");
    }

    private Map<String, List<String>> installAndInspect(String language) throws Exception {
        var database = TestInfrastructure.isolated();
        var dataSource = new DriverManagerDataSource(database.url(), database.username(), database.password());
        var jdbc = JdbcClient.create(dataSource);
        var flyway = Flyway.configure().dataSource(dataSource).defaultSchema("public")
                .locations("classpath:db/migration/" + language).failOnMissingLocations(true).load();

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(flyway.info().all()).extracting(migration -> migration.getScript())
                .containsExactly("V1__create_product_schema.sql");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        var tables = jdbc.sql("SELECT tablename FROM pg_tables WHERE schemaname='freesia'").query(String.class).list();
        assertThat(tables).isNotEmpty();
        for (String table : tables) {
            assertThat(table).matches("[a-z_]+");
            assertThat(jdbc.sql("SELECT count(*) FROM freesia." + table
                    + " WHERE creator_name IS DISTINCT FROM 'System' OR creator_id IS NOT NULL")
                    .query(Long.class).single()).as("seed creators in %s", table).isZero();
        }
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_account").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_bootstrap WHERE purpose='first-super' AND completed_at IS NULL")
                .query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT column_default FROM information_schema.columns
                WHERE table_schema='freesia' AND table_name='sys_profile' AND column_name='language'
                """).query(String.class).single()).startsWith("'" + language + "'");
        assertThat(jdbc.sql("SELECT name FROM freesia.sys_organization").query(String.class).list())
                .containsExactly(language.equals("en") ? "System Organization" : "系统组织");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM freesia.sys_menu m WHERE NOT EXISTS (
                    SELECT 1 FROM freesia.sys_role_menu_permission p JOIN freesia.sys_role r ON r.id=p.role_id
                    WHERE p.menu_id=m.id AND r.role_code='R_SUPER' AND r.built_in AND r.enabled AND r.data_scope='ALL')
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT name FROM freesia.mail_group WHERE enabled").query(String.class).list())
                .containsExactly(language.equals("en") ? "Default group" : "默认分组");
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.mail_account").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.mail_template").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT role_name FROM freesia.sys_role ORDER BY role_code").query(String.class).list())
                .containsExactlyElementsOf(language.equals("en")
                        ? List.of("Super administrator")
                        : List.of("超级管理员"));
        assertThat(jdbc.sql("SELECT icon FROM freesia.sys_menu WHERE name='System' AND parent_id IS NULL").query(String.class).single())
                .isEqualTo("ri:apps-2-line");
        assertThat(jdbc.sql("SELECT title FROM freesia.sys_menu WHERE name='Organization'").query(String.class).single())
                .isEqualTo(language.equals("en") ? "Organization structure" : "组织架构");
        assertThat(jdbc.sql("SELECT title FROM freesia.sys_menu WHERE name='MailAccountTest'").query(String.class).single())
                .isEqualTo(language.equals("en") ? "Test sending accounts" : "测试发件账号");
        assertThat(jdbc.sql("SELECT title FROM freesia.sys_menu WHERE name='MailTemplateEditor' AND auth_mark='system:mail-template:editor'")
                .query(String.class).single()).isEqualTo(language.equals("en") ? "Mail editor" : "邮件编辑器");
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_menu WHERE auth_mark='system:role:members'")
                .query(Integer.class).single()).isZero();
        PermissionContract.verifyInstallation(jdbc, language);
        var queries = jdbc.sql("""
                SELECT q.title FROM freesia.sys_menu q JOIN freesia.sys_menu page ON page.id=q.parent_id
                WHERE q.menu_type='button' AND q.auth_mark LIKE '%:query'
                AND NOT EXISTS (SELECT 1 FROM freesia.sys_menu other WHERE other.parent_id=q.parent_id
                    AND other.id<>q.id AND other.sort<=q.sort)
                """).query(String.class).list();
        assertThat(queries).hasSize(18).allSatisfy(title -> assertThat(title).startsWith(language.equals("en") ? "Query " : "查询"));
        assertThat(jdbc.sql("""
                SELECT page.name FROM freesia.sys_menu page JOIN freesia.sys_menu action ON action.parent_id=page.id
                WHERE action.auth_mark LIKE 'system:log:%:query' AND action.menu_type='button' AND page.auth_mark IS NULL
                ORDER BY page.sort
                """).query(String.class).list()).containsExactly("LoginLog", "OperationLog", "ApiLog", "LogArchive");

        assertThat(jdbc.sql("SELECT title FROM freesia.sys_menu WHERE name IN ('LoginLog','OperationLog','ApiLog') ORDER BY sort")
                .query(String.class).list()).containsExactlyElementsOf(language.equals("en")
                ? List.of("Login Logs", "Operation Logs", "Access Logs") : List.of("登录日志", "操作日志", "访问日志"));

        assertThat(jdbc.sql("""
                SELECT parent.title || '/' || page.title FROM freesia.sys_menu parent
                JOIN freesia.sys_menu page ON page.parent_id=parent.id
                WHERE parent.parent_id IS NULL AND parent.name IN ('MailManagement','StorageManagement','Config')
                ORDER BY parent.sort,page.sort
                """).query(String.class).list()).containsExactlyElementsOf(language.equals("en")
                ? List.of("Mail management/Mailbox settings", "Mail management/Mailbox groups",
                    "Mail management/Mail templates", "Mail management/Send records",
                    "Storage management/Files", "Storage management/Storage settings",
                    "Configuration/Access control", "Configuration/Verification settings", "Configuration/Log settings",
                    "Configuration/Brand settings")
                : List.of("邮箱管理/邮箱配置", "邮箱管理/邮箱分组", "邮箱管理/邮件模版", "邮箱管理/发送记录",
                    "存储管理/文件管理", "存储管理/存储配置", "配置管理/访问控制", "配置管理/验证设置", "配置管理/日志设置",
                    "配置管理/品牌维护"));
        assertThat(jdbc.sql("""
                SELECT action.auth_mark FROM freesia.sys_menu page JOIN freesia.sys_menu action ON action.parent_id=page.id
                WHERE page.name='MailGroup' ORDER BY action.sort
                """).query(String.class).list()).containsExactly("system:mail-group:query", "system:mail-group:create",
                "system:mail-group:update", "system:mail-group:enable", "system:mail-group:delete");

        List<String> tableComments = jdbc.sql("""
                SELECT obj_description(c.oid, 'pg_class') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='freesia' AND c.relkind='r' ORDER BY c.relname
                """).query(String.class).list();
        List<String> columnComments = jdbc.sql("""
                SELECT col_description(c.oid, a.attnum)
                FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                JOIN pg_attribute a ON a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped
                WHERE n.nspname='freesia' AND c.relkind='r' ORDER BY c.relname, a.attnum
                """).query(String.class).list();
        assertThat(tableComments).hasSize(40).allSatisfy(comment -> assertThat(comment).isNotBlank());
        assertThat(columnComments).hasSize(447).allSatisfy(comment -> assertThat(comment).isNotBlank());
        if (language.equals("en")) {
            assertThat(tableComments).allSatisfy(comment -> assertThat(comment.chars().allMatch(value -> value < 128)).isTrue());
            assertThat(columnComments).allSatisfy(comment -> assertThat(comment.chars().allMatch(value -> value < 128)).isTrue());
        } else {
            assertThat(jdbc.sql("SELECT col_description('freesia.sys_account'::regclass, 1)")
                    .query(String.class).single()).contains("账号主键");
        }
        var changedLanguage = Flyway.configure().dataSource(dataSource).defaultSchema("public")
                .locations("classpath:db/migration/" + (language.equals("en") ? "zh" : "en")).load();
        assertThatThrownBy(() -> changedLanguage.migrate()).isInstanceOf(FlywayException.class)
                .as("changing the baseline language is not an existing-database translation")
                .hasMessageContaining("checksum mismatch");

        Map<String, List<String>> snapshot = new LinkedHashMap<>();
        snapshot.put("columns", jdbc.sql("""
                SELECT c.relname || '.' || a.attname || '|' || format_type(a.atttypid, a.atttypmod)
                    || '|' || a.attnotnull || '|' || CASE
                        WHEN c.relname='sys_profile' AND a.attname='language' THEN '<baseline-language>'
                        ELSE coalesce(pg_get_expr(d.adbin, d.adrelid), '') END
                FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                JOIN pg_attribute a ON a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped
                LEFT JOIN pg_attrdef d ON d.adrelid=c.oid AND d.adnum=a.attnum
                WHERE n.nspname='freesia' AND c.relkind='r' ORDER BY c.relname, a.attnum
                """).query(String.class).list());
        snapshot.put("constraints", jdbc.sql("""
                SELECT c.relname || '|' || k.conname || '|' || pg_get_constraintdef(k.oid)
                FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='freesia' ORDER BY c.relname, k.conname
                """).query(String.class).list());
        snapshot.put("indexes", jdbc.sql("""
                SELECT indexdef FROM pg_indexes WHERE schemaname='freesia' ORDER BY indexname
                """).query(String.class).list());
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_file_access").query(Integer.class).single()).isZero();
        verifyStorageExamples(jdbc);
        snapshot.put("storage", jdbc.sql("""
                SELECT (to_jsonb(r) - ARRAY['id','config_id','created_at'])::text
                FROM freesia.sys_file_config_revision r JOIN freesia.sys_file_config c ON r.config_id=c.id
                ORDER BY c.storage
                """).query(String.class).list());
        snapshot.put("log-policy", jdbc.sql("""
                SELECT to_jsonb(p)::text FROM freesia.sys_log_policy p ORDER BY scope_key
                """).query(String.class).list());
        snapshot.put("roles", jdbc.sql("""
                SELECT (to_jsonb(r) - ARRAY['id','role_name','created_at','updated_at'])::text
                FROM freesia.sys_role r ORDER BY role_code
                """).query(String.class).list());
        var titles = jdbc.sql("""
                SELECT name || '|' || coalesce(title_i18n->>'zh', title) || '|' || coalesce(title_i18n->>'en', title)
                FROM freesia.sys_menu WHERE jsonb_exists(title_i18n, :other) ORDER BY name
                """).param("other", language.equals("en") ? "zh" : "en").query(String.class).list();
        assertThat(titles).hasSize(102).contains("Account|账号管理|Accounts");
        snapshot.put("localizedTitles", titles);
        snapshot.put("menus", jdbc.sql("""
                SELECT ((to_jsonb(m) - ARRAY['id','parent_id','title','title_i18n','created_at','updated_at'])
                    || jsonb_build_object('parent_name', p.name))::text
                FROM freesia.sys_menu m LEFT JOIN freesia.sys_menu p ON p.id=m.parent_id ORDER BY m.name
                """).query(String.class).list());
        snapshot.put("permissions", jdbc.sql("""
                SELECT r.role_code || '|' || m.name FROM freesia.sys_role_menu_permission p
                JOIN freesia.sys_role r ON r.id=p.role_id JOIN freesia.sys_menu m ON m.id=p.menu_id
                ORDER BY r.role_code, m.name
                """).query(String.class).list());
        snapshot.put("organizations",jdbc.sql("""
                SELECT (to_jsonb(o) - ARRAY['id','parent_id','name','created_at','updated_at'])::text
                FROM freesia.sys_organization o ORDER BY code
                """).query(String.class).list());
        snapshot.put("access-policy", jdbc.sql("""
                SELECT (to_jsonb(p) - 'id')::text FROM freesia.sys_access_control p ORDER BY scope_key
                """).query(String.class).list());
        snapshot.put("verification-policy", jdbc.sql("""
                SELECT to_jsonb(p)::text FROM freesia.sys_verification_policy p ORDER BY scene
                """).query(String.class).list());
        return snapshot;
    }

    private void verifyStorageExamples(JdbcClient jdbc) {
        record Storage(int storage, boolean enabled, boolean master, String basePath, String endpoint,
                       Integer port, String ftpMode, String bucket, String region) {}

        // Include missing or stale revision links, even if both language scripts have the same defect.
        assertThat(jdbc.sql("""
                SELECT count(*) FROM freesia.sys_file_config c FULL JOIN freesia.sys_file_config_revision r
                ON c.id=r.config_id AND c.revision=r.revision
                WHERE c.id IS NULL OR r.id IS NULL OR c.deleted OR c.revision<>1 OR btrim(c.name)=''
                    OR r.authority IS NOT NULL OR r.path_style
                """).query(Integer.class).single()).as("invalid initial storage revisions").isZero();
        assertThat(jdbc.sql("""
                SELECT c.storage,c.enabled,c.is_default AS master,r.base_path,r.endpoint,r.port,r.ftp_mode,r.bucket,r.region
                FROM freesia.sys_file_config c JOIN freesia.sys_file_config_revision r
                ON c.id=r.config_id AND c.revision=r.revision ORDER BY c.storage
                """).query(Storage.class).list()).containsExactly(
                new Storage(1, true, false, "", null, null, null, null, null),
                new Storage(10, true, true, "uploads", null, null, null, null, null),
                new Storage(11, false, false, "/uploads", "ftp.example.invalid", 21, "Passive", null, null),
                new Storage(12, false, false, "/uploads", "sftp.example.invalid", 22, null, null, null),
                new Storage(20, false, false, "uploads", "https://s3.example.invalid", null, null,
                        "freesia-uploads", "us-east-1"));
    }
}
