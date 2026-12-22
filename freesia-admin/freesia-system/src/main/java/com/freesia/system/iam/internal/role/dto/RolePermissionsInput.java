package com.freesia.system.iam.internal.role.dto;

import java.util.List;
import java.util.UUID;

public record RolePermissionsInput(String dataScope, List<UUID> customOrganizationIds, List<UUID> menuIds) {
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void rejectUnknown(String name,Object value) {
        throw new IllegalArgumentException("Unsupported role field");
    }
}
