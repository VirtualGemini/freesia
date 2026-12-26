package com.freesia.system.iam.internal.role.dto;

import java.time.Instant;

public record RoleSearch(String roleName,String roleCode,String description,Boolean enabled,Integer type,
                         Instant createTimeStart,Instant createTimeEnd,Instant updateTimeStart,Instant updateTimeEnd) {}
