package com.freesia.system.iam.internal.role.query;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.result.PageResult;
import com.freesia.system.iam.internal.authorization.query.PermissionQueries;
import com.freesia.system.iam.internal.menu.query.MenuTitles;
import com.freesia.system.iam.internal.role.dto.PermissionOption;
import com.freesia.system.iam.internal.role.dto.RoleDetail;
import com.freesia.system.iam.internal.role.dto.RoleSearch;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
public class RoleManagementQueries {
    private static final int ASSIGNMENT_BATCH = 512;
    private static final String DETAILS = """
            r.id,r.role_code,r.role_name,r.description,r.enabled,r.built_in,r.data_scope,r.created_at,r.updated_at,
            ARRAY(SELECT organization_id FROM freesia.sys_role_scope_organization WHERE role_id=r.id ORDER BY organization_id) organizations,
            ARRAY(SELECT menu_id FROM freesia.sys_role_menu_permission WHERE role_id=r.id ORDER BY menu_id) menus
            """;
    private final JdbcClient jdbc;

    public RoleManagementQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public RoleDetail detail(UUID id) {
        return jdbc.sql("SELECT " + DETAILS + " FROM freesia.sys_role r WHERE id=:id AND NOT deleted")
                .param("id", id).query((rs, row) -> read(rs))
                .optional().orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND));
    }

    private static RoleDetail read(ResultSet rs) throws SQLException {
        return new RoleDetail(rs.getObject("id", UUID.class), rs.getString("role_code"), rs.getString("role_name"),
                rs.getString("description"), rs.getBoolean("enabled"), rs.getBoolean("built_in") ? 0 : 1,
                rs.getString("data_scope"), ids(rs, "organizations"), ids(rs, "menus"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private static List<UUID> ids(ResultSet rs, String column) throws SQLException {
        var array = rs.getArray(column);
        try { return List.of((UUID[]) array.getArray()); }
        finally { array.free(); }
    }

    public record AssignmentState(boolean builtIn, boolean enabled) {}

    public Map<UUID, AssignmentState> assignmentStates(List<UUID> ids) {
        var result = new HashMap<UUID, AssignmentState>();
        for (int start = 0; start < ids.size(); start += ASSIGNMENT_BATCH) {
            var batch = ids.subList(start, Math.min(start + ASSIGNMENT_BATCH, ids.size()));
            jdbc.sql("SELECT id,built_in,enabled FROM freesia.sys_role WHERE id IN (:ids) AND NOT deleted")
                    .param("ids", batch).query(rs -> {
                        result.put(rs.getObject("id", UUID.class),
                                new AssignmentState(rs.getBoolean("built_in"), rs.getBoolean("enabled")));
                    });
        }
        return result;
    }

    public RoleDetail forWrite(UUID id) {
        var role = detail(id);
        if (role.type() == 0) throw new ApiException(CommonErrorCode.FORBIDDEN);
        return role;
    }

    public PageResult<RoleDetail> list(RoleSearch search, int current, int size) {
        int limit = Math.clamp(size, 1, 100);
        var params = new HashMap<String, Object>();
        String where = " WHERE NOT deleted";
        if (!search.roleName().isEmpty()) {
            where += " AND role_name ILIKE :name";
            params.put("name", "%" + search.roleName() + "%");
        }
        if (!search.roleCode().isEmpty()) {
            where += " AND role_code ILIKE :code";
            params.put("code", "%" + search.roleCode() + "%");
        }
        if (search.description() != null && !search.description().isEmpty()) {
            // Literal substring, not an ILIKE pattern. Use locale-independent Unicode casing.
            where += " AND strpos(lower(description COLLATE pg_unicode_fast),:description)>0";
            params.put("description", search.description().toLowerCase(Locale.ROOT));
        }
        if (search.enabled() != null) {
            where += " AND enabled=:enabled";
            params.put("enabled", search.enabled());
        }
        if (search.type() != null) {
            where += " AND (CASE WHEN built_in THEN 0 ELSE 1 END)=:type";
            params.put("type", search.type());
        }
        where += interval(params, "created_at", search.createTimeStart(), search.createTimeEnd());
        where += interval(params, "updated_at", search.updateTimeStart(), search.updateTimeEnd());

        // One snapshot, including empty pages. Only page rows need the two independent grant lists.
        String sql = "WITH filtered AS NOT MATERIALIZED (SELECT * FROM freesia.sys_role" + where + """
                ), page AS (SELECT * FROM filtered ORDER BY created_at DESC,id DESC LIMIT :limit OFFSET :offset)
                SELECT totals.total,
                """ + DETAILS + """
                FROM (SELECT count(*) AS total FROM filtered) totals LEFT JOIN page r ON true
                ORDER BY r.created_at DESC,r.id DESC
                """;
        return jdbc.sql(sql).params(params).param("limit", limit).param("offset", Math.max(0L, current - 1L) * limit)
                .query(rs -> {
                    var records = new ArrayList<RoleDetail>();
                    long total = 0;
                    while (rs.next()) {
                        total = rs.getLong("total");
                        if (rs.getObject("id") != null) records.add(read(rs));
                    }
                    return new PageResult<>(records, current, limit, total);
                });
    }

    private static String interval(Map<String, Object> params, String column, Instant start, Instant end) {
        String sql = "";
        // PostgreSQL timestamps are microseconds. Round inclusive bounds inward, not to the nearest tick.
        if (start != null) {
            var floor = start.truncatedTo(ChronoUnit.MICROS);
            sql += " AND " + column + (floor.equals(start) ? ">=:" : ">:") + column + "Start";
            params.put(column + "Start", floor.atOffset(ZoneOffset.UTC));
        }
        if (end != null) {
            sql += " AND " + column + "<=:" + column + "End";
            params.put(column + "End", end.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC));
        }
        return sql;
    }

    public List<PermissionOption> options() {
        return jdbc.sql(PermissionQueries.ACTIVE_NODES + """
                SELECT action.id,coalesce(action.parent_id,(
                    SELECT menu.id FROM freesia.sys_menu menu
                    WHERE action.menu_type='button' AND menu.menu_type='menu'
                    AND lower(menu.name)=split_part(action.auth_mark,':',2)
                    AND menu.enabled AND NOT menu.deleted ORDER BY menu.sort,menu.id LIMIT 1
                )) parent_id,action.name,action.title,action.auth_mark,action.menu_type,
                  action.title_i18n->>'zh' title_zh,action.title_i18n->>'en' title_en
                FROM freesia.sys_menu action JOIN active_nodes active ON active.id=action.id ORDER BY action.sort,action.id
                """)
                .query((rs, row) -> new PermissionOption(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
                        rs.getString("name"), rs.getString("title"), MenuTitles.read(rs),
                        rs.getString("auth_mark"), rs.getString("menu_type")))
                .list();
    }
}
