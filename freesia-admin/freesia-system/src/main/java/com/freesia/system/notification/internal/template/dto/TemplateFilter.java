package com.freesia.system.notification.internal.template.dto;

import java.time.Instant;

public record TemplateFilter(Integer page, Integer size, String name, String sendType, String language, String templateType,
                             Integer enabled, String remark, Instant createTimeStart, Instant createTimeEnd,
                             Instant updateTimeStart, Instant updateTimeEnd) {}
