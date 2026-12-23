package com.freesia.system.iam.internal.menu.query;

import com.freesia.system.iam.internal.menu.dto.Route;
import com.freesia.system.iam.internal.authorization.query.PermissionQueries;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class NavigationQueries {
    private final JdbcClient jdbc;
    public NavigationQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    private record Node(UUID id, UUID parent, String name, String path, String component, String redirect, Map<String,Object> meta) {}

    public List<Route> navigation(UUID account) {
        // Only a checked query action opens a query-backed page. A partially checked
        // parent is a navigation container, not a persisted grant to it or its siblings.
        var nodes = jdbc.sql(PermissionQueries.EFFECTIVE_GRANTS + """
                , authorized(id,parent_id) AS (
                SELECT page.id,page.parent_id FROM freesia.sys_menu page
                JOIN active_nodes active ON active.id=page.id
                WHERE page.menu_type='menu' AND CASE WHEN EXISTS (
                    SELECT 1 FROM freesia.sys_menu q WHERE q.parent_id=page.id AND NOT q.deleted
                    AND q.menu_type='button' AND q.auth_mark LIKE '%:query'
                ) THEN EXISTS (
                    SELECT 1 FROM effective_grants g WHERE g.parent_id=page.id
                    AND g.menu_type='button' AND g.auth_mark LIKE '%:query'
                ) ELSE EXISTS (SELECT 1 FROM effective_grants g WHERE g.id=page.id)
                    AND page.component IS DISTINCT FROM '/index/index' END
                UNION
                SELECT parent.id,parent.parent_id FROM freesia.sys_menu parent JOIN authorized child ON parent.id=child.parent_id
                WHERE parent.enabled AND NOT parent.deleted AND parent.menu_type='menu')
                SELECT m.*,m.title_i18n->>'zh' title_zh,m.title_i18n->>'en' title_en FROM freesia.sys_menu m JOIN authorized granted ON granted.id=m.id ORDER BY m.sort,m.id
                """).param("id", account).query((rs, row) -> {
            Map<String,Object> meta = new LinkedHashMap<>();
            for (String flag : List.of("keep_alive","is_hide","is_hide_tab","is_iframe","show_badge","fixed_tab","is_full_page")) {
                String name = switch(flag) {
                    case "keep_alive" -> "keepAlive"; case "is_hide" -> "isHide"; case "is_hide_tab" -> "isHideTab";
                    case "is_iframe" -> "isIframe"; case "show_badge" -> "showBadge"; case "fixed_tab" -> "fixedTab";
                    default -> "isFullPage";
                };
                meta.put(name, rs.getBoolean(flag));
            }
            meta.put("titleI18n", MenuTitles.read(rs));
            meta.put("title", rs.getString("title")); meta.put("icon", rs.getString("icon"));
            meta.put("link", rs.getString("link")); meta.put("authMark", rs.getString("auth_mark"));
            meta.put("activePath", rs.getString("active_path")); meta.put("showTextBadge", rs.getString("show_text_badge"));
            return new Node(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
                    rs.getString("name"), rs.getString("path"), rs.getString("component"), rs.getString("redirect"), meta);
        }).list();
        var buttons = jdbc.sql(PermissionQueries.EFFECTIVE_GRANTS + """
                SELECT DISTINCT m.id,m.parent_id,m.title,m.auth_mark,m.sort,
                    m.title_i18n->>'zh' title_zh,m.title_i18n->>'en' title_en FROM freesia.sys_menu m
                JOIN effective_grants g ON g.id=m.id WHERE m.menu_type='button' ORDER BY m.sort,m.id
                """).param("id", account).query((rs, row) -> {
            Map<String,Object> button = new LinkedHashMap<>();
            button.put("id", rs.getObject("id", UUID.class));
            button.put("titleI18n", MenuTitles.read(rs));
            button.put("title", rs.getString("title"));
            button.put("authMark", rs.getString("auth_mark"));
            button.put("sort", rs.getInt("sort"));
            return new Button(rs.getObject("parent_id", UUID.class), button);
        }).list();
        for (Node node : nodes) {
            node.meta().put("authList", buttons.stream().filter(button -> node.id().equals(button.parent()))
                    .map(Button::meta).toList());
        }
        return branch(nodes, null, new HashSet<>());
    }
    private static List<Route> branch(List<Node> nodes, UUID parent, Set<UUID> visited) {
        List<Route> result = new ArrayList<>();
        for (Node node : nodes) if (Objects.equals(parent, node.parent()) && visited.add(node.id())) {
            result.add(new Route(node.id(), node.parent(), node.name(), node.path(), node.component(), node.redirect(), node.meta(), branch(nodes, node.id(), visited)));
        }
        return result;
    }
    private record Button(UUID parent, Map<String,Object> meta) {}
}
