package com.freesia.system.notification.internal.template.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import java.util.UUID;

/** Creation with omitted content starts with the chosen built-in; explicitly empty/null content is never a default. */
public final class TemplateInput {
    public UUID id;
    public UUID copyFromId;
    public String name, type, sendType, language, templateType;
    public Integer enabled, sort;
    private String subject, content, remark;
    private boolean hasSubject, hasContent, hasRemark;

    @JsonSetter public void setSubject(String value) { hasSubject = true; subject = value; }
    @JsonSetter public void setContent(String value) { hasContent = true; content = value; }
    @JsonSetter public void setRemark(String value) { hasRemark = true; remark = value; }

    public String subjectOr(String fallback) { return hasSubject ? subject : fallback; }
    public String contentOr(String fallback) { return hasContent ? content : fallback; }
    public String remarkOr(String fallback) { return hasRemark ? remark : fallback; }
}
