package com.freesia.system.notification.internal.template.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MailTemplate(UUID id, String name, String sendType, String language, String templateType,
                           String subject, @JsonInclude(JsonInclude.Include.NON_NULL) String content, int enabled,
                           int sort, String remark, Instant createTime, Instant updateTime,
                           @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> layerNames) {
    @com.fasterxml.jackson.annotation.JsonProperty("type") public String type() { return sendType; }
    public MailTemplate summary() {
        return new MailTemplate(id, name, sendType, language, templateType, subject, null, enabled, sort, remark, createTime, updateTime, List.of());
    }
    @Override public String toString() { return "MailTemplate[id=" + id + "]"; }
}
