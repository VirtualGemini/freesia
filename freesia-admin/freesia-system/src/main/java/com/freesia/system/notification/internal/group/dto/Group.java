package com.freesia.system.notification.internal.group.dto;

import java.time.Instant;
import java.util.UUID;

public record Group(UUID id,String name,int active,int sort,long accountCount,String remark,Instant createTime,Instant updateTime) {}
