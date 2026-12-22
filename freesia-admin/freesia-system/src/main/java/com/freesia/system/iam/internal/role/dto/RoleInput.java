package com.freesia.system.iam.internal.role.dto;

public record RoleInput(String roleCode, String roleName, String description, boolean enabled) {
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void rejectUnknown(String name,Object value) {
        throw new IllegalArgumentException("Unsupported role field");
    }
}
