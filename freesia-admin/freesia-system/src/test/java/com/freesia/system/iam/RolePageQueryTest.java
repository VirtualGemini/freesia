package com.freesia.system.iam;

import com.freesia.system.TestInfrastructure;
import com.freesia.system.iam.internal.role.dto.RoleDetail;
import com.freesia.system.iam.internal.role.dto.RoleSearch;
import com.freesia.system.iam.internal.role.query.RoleManagementQueries;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RolePageQueryTest {
    @Test
    void filtersBeforePagingAndLoadsOnlyOneSnapshotIncludingGrantsAndExactTotal() {
        var env = TestInfrastructure.isolated();
        // Outside a transaction this unpooled data source is acquired once per JdbcClient query.
        var source = new DriverManagerDataSource(env.url(), env.username(), env.password()) {
            int reads;

            @Override
            public Connection getConnection() throws SQLException {
                reads++;
                return super.getConnection();
            }
        };
        Flyway.configure().dataSource(source).locations("classpath:db/migration/zh").load().migrate();
        var jdbc = JdbcClient.create(source);
        jdbc.sql("""
                INSERT INTO freesia.sys_role(role_name,role_code,description,enabled,deleted,created_at,updated_at,data_scope)
                SELECT 'Viewer '||i,'VIEW_'||i,CASE WHEN i=1 THEN 'Axx' ELSE 'A%_' END,i<>2,i=3,
                       '2026-01-01Z','2026-02-01Z','CUSTOM_ORGS' FROM generate_series(1,103) i
                """).update();
        var ids = jdbc.sql("""
                SELECT id FROM freesia.sys_role WHERE role_code LIKE 'VIEW%' AND enabled AND NOT deleted
                AND description='A%_' ORDER BY id DESC
                """).query(UUID.class).list();
        var selected = ids.get(10);
        jdbc.sql("""
                INSERT INTO freesia.sys_role_menu_permission(role_id,menu_id)
                SELECT :role,id FROM freesia.sys_menu ORDER BY id LIMIT 3
                """).param("role", selected).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_role_scope_organization(role_id,organization_id)
                SELECT :role,id FROM freesia.sys_organization WHERE is_root
                """).param("role", selected).update();

        var roles = new RoleManagementQueries(jdbc);
        var created = Instant.parse("2026-01-01T00:00:00Z");
        var updated = Instant.parse("2026-02-01T00:00:00Z");
        var search = new RoleSearch("viewer", "view", "a%_", true, 1, created, created, updated, updated);
        source.reads = 0;
        var page = roles.list(search, 2, 10);
        assertThat(source.reads).isOne();
        assertThat(page.total()).isEqualTo(100);
        assertThat(page.records()).extracting(RoleDetail::roleId).containsExactlyElementsOf(ids.subList(10, 20));
        var first = page.records().getFirst();
        assertThat(first).isEqualTo(roles.detail(selected));
        assertThat(first.menuIds()).hasSize(3).doesNotHaveDuplicates();
        assertThat(first.customOrganizationIds()).hasSize(1);
        assertThat(page.records().getLast().menuIds()).isEmpty();

        var empty = roles.list(search, Integer.MAX_VALUE, 500);
        assertThat(empty.records()).isEmpty();
        assertThat(empty.total()).isEqualTo(100);
        assertThat(empty.size()).isEqualTo(100);
        var after = new RoleSearch("", "", "", null, 1, created.plusNanos(1), null, null, null);
        assertThat(roles.list(after, 1, 10).total()).isZero();
        var before = new RoleSearch("", "", "", null, 1, null, null, null, updated.minusNanos(1));
        assertThat(roles.list(before, 1, 10).total()).isZero();
    }
}
