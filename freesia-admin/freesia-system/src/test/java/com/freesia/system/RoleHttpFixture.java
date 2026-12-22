package com.freesia.system;

import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** Exercise the same two commands as the role list and its permission drawer. */
public final class RoleHttpFixture {
    private RoleHttpFixture() {}

    @FunctionalInterface
    public interface Command {
        JsonNode send(String method, String path, Map<String, Object> body) throws Exception;
    }

    public static String configuredRole(Command command, String code, String name, String scope,
                                        List<String> organizations, List<String> menus) throws Exception {
        String id = command.send("POST", "/api/role", Map.of("roleCode", code, "roleName", name,
                "description", "", "enabled", true)).asString();
        command.send("PUT", "/api/role/" + id + "/permissions", Map.of("dataScope", scope,
                "customOrganizationIds", organizations, "menuIds", menus));
        return id;
    }
}
