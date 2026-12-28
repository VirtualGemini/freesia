package com.freesia.system.notification.internal.template.service;

import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.management.service.MailManagement;
import com.freesia.system.notification.internal.template.dto.MailTemplate;
import com.freesia.system.notification.internal.template.dto.Metadata;
import com.freesia.system.notification.internal.template.dto.RenderedMail;
import com.freesia.system.notification.internal.template.query.BuiltinTemplates;
import com.freesia.system.notification.internal.template.query.TemplateQueries;
import org.springframework.stereotype.Service;

import java.util.*;
import static com.freesia.system.notification.internal.template.dto.TemplateErrors.invalid;
import static com.freesia.system.notification.internal.template.service.TemplateVariables.*;

@Service
public final class MailTemplates {
    private final TemplateQueries queries;
    private final BuiltinTemplates builtins;
    private final MailManagement management;
    public MailTemplates(TemplateQueries queries, BuiltinTemplates builtins, MailManagement management) {
        this.queries = queries; this.builtins = builtins; this.management = management;
    }

    /** Sender seam. An invalid active definition or caller input is an error, never a reason to switch templates. */
    public RenderedMail render(MailPurpose purpose, String language, Map<String, ?> variables) {
        BuiltinTemplates.requireKey(purpose, language);
        MailTemplate template = management.transaction(() -> queries.enabled(purpose, language).orElseGet(() -> builtins.get(purpose, language)));
        return renderDefinition(purpose, template.subject(), template.content(), variables);
    }

    public static RenderedMail preview(MailPurpose purpose, String language, String subject, String content) {
        return preview(purpose, language, subject, content, SAMPLE.get("appName").toString());
    }

    public static RenderedMail preview(MailPurpose purpose, String language, String subject, String content, String product) {
        BuiltinTemplates.requireKey(purpose, language);
        var values = new HashMap<String, Object>(sample(purpose));
        values.put("appName", product);
        return renderDefinition(purpose, subject, content, values);
    }
    private static RenderedMail renderDefinition(MailPurpose purpose, String subject, String content, Map<String, ?> variables) {
        subjectText(subject);
        if (subject.codePointCount(0, subject.length()) > 500) throw invalid("SUBJECT_SIZE");
        var bindings = new TemplateVariables(purpose, variables);
        String renderedSubject = bindings.substitute(subject, new HashSet<>(), 1000, "SUBJECT_SIZE");
        if (renderedSubject.codePointCount(0, renderedSubject.length()) > 500) throw invalid("SUBJECT_SIZE");
        subjectText(renderedSubject);
        var parts = HtmlMailContent.parse(content, bindings);
        if (purpose.isCode() && !parts.readableKeys().containsAll(Set.of("code", "validityMinutes"))) throw invalid("READABLE_CODE_AND_EXPIRY");
        return new RenderedMail(renderedSubject, parts.html(), parts.text());
    }

    public static Metadata metadata(String product) {
        var values = new HashMap<>(SAMPLE);
        values.put("appName", product);
        return new Metadata(Arrays.stream(MailPurpose.values()).filter(MailPurpose::isTemplate).map(Enum::name).toList(),
                List.of("SYSTEM", "CUSTOM"), ALL, BuiltinTemplates.LANGUAGES, values);
    }
}
