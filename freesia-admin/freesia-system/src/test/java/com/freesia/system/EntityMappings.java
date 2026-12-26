package com.freesia.system;

import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import com.mybatisflex.core.table.ColumnInfo;
import com.mybatisflex.core.table.TableInfoFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Check the actual Flex write projections, including inherited properties and explicit column names. */
public final class EntityMappings {
    private EntityMappings() {}

    private static final Map<Class<?>, Set<String>> TYPES = Map.of(
            UUID.class, Set.of("uuid"), String.class, Set.of("varchar", "text"),
            int.class, Set.of("int4"), Integer.class, Set.of("int4"),
            boolean.class, Set.of("bool"), Boolean.class, Set.of("bool"));

    private record Column(String name, String type, boolean required, boolean primary, String defaultValue) {}

    public static void verify(JdbcClient jdbc) {
        var entities = ProductionClasses.production.stream().filter(type -> type.isAnnotatedWith(Table.class)).toList();
        assertThat(entities).extracting(type -> type.getAnnotationOfType(Table.class).value())
                .contains("sys_account", "sys_menu", "sys_organization", "sys_role");
        for (var entity : entities) {
            var table = TableInfoFactory.ofEntityClass(entity.reflect());
            assertThat(table.getSchema()).as(entity.getName()).isEqualTo("freesia");
            var columns = jdbc.sql("""
                    SELECT a.attname,t.typname,a.attnotnull AND d.oid IS NULL AS required,
                           a.attnum = ANY(k.conkey) AS pk,pg_get_expr(d.adbin,d.adrelid) AS default_value
                    FROM pg_class c JOIN pg_attribute a ON a.attrelid=c.oid
                    JOIN pg_type t ON t.oid=a.atttypid
                    LEFT JOIN pg_attrdef d ON d.adrelid=c.oid AND d.adnum=a.attnum
                    LEFT JOIN pg_constraint k ON k.conrelid=c.oid AND k.contype='p'
                    WHERE c.relnamespace='freesia'::regnamespace AND c.relname=:table
                      AND a.attnum>0 AND NOT a.attisdropped
                    """).param("table", table.getTableName())
                    .query((rs, n) -> new Column(rs.getString(1), rs.getString(2), rs.getBoolean(3),
                            rs.getBoolean(4), rs.getString(5))).list();
            var fields = new ArrayList<ColumnInfo>(table.getColumnInfoList());
            fields.addAll(table.getPrimaryKeyList());
            assertThat(fields).as(entity.getName()).extracting(ColumnInfo::getProperty)
                    .containsExactlyInAnyOrderElementsOf(TableInfoFactory.getColumnFields(entity.reflect()).stream()
                            .map(Field::getName).toList());
            assertThat(fields).as(entity.getName()).extracting(ColumnInfo::getColumn)
                    .doesNotHaveDuplicates().contains("creator_id", "creator_name")
                    .containsAll(columns.stream().filter(Column::required).map(Column::name).toList());
            assertThat(table.getPrimaryKeyList()).singleElement().satisfies(key ->
                    assertThat(key.getKeyType()).isEqualTo(KeyType.Auto));
            assertThat(columns).filteredOn(Column::primary).singleElement().satisfies(key -> {
                assertThat(key.name()).isEqualTo(table.getPrimaryKeyList().getFirst().getColumn());
                assertThat(key.defaultValue()).isEqualTo("uuidv7()");
            });
            for (var field : fields) {
                assertThat(columns).as("%s.%s -> %s", entity.getSimpleName(), field.getProperty(), field.getColumn())
                        .filteredOn(c -> c.name().equals(field.getColumn())).singleElement()
                        .extracting(Column::type).isIn(TYPES.getOrDefault(field.getPropertyType(), Set.of()));
            }
        }
    }
}
