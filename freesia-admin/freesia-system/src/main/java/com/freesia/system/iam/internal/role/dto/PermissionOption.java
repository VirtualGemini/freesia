package com.freesia.system.iam.internal.role.dto;

import java.util.Map;
import java.util.UUID;

public record PermissionOption(UUID id, UUID parentId, String name, String title, Map<String, String> titleI18n,
                               String authMark, String menuType) {}
