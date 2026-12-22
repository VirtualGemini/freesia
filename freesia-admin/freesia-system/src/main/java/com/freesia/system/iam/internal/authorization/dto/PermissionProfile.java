package com.freesia.system.iam.internal.authorization.dto;

import com.freesia.framework.security.DataRange;
import java.util.Map;
import java.util.UUID;

public record PermissionProfile(Map<String,DataRange> use, UUID organizationId) {}
