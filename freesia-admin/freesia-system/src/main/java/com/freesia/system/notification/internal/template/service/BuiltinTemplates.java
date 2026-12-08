package com.freesia.system.notification.internal.template.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.template.dto.MailTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Program-owned catalog, never a set of editable database rows. IDs depend only on the stable key. */
@Component
public final class BuiltinTemplates {
    static final List<String> LANGUAGES = List.of("zh", "en");
    private final Map<UUID, MailTemplate> templates;

    public BuiltinTemplates() {
        var catalog = new LinkedHashMap<UUID, MailTemplate>();
        for (String language : LANGUAGES) {
            Properties entries = new Properties();
            try (var resource = Objects.requireNonNull(getClass().getResourceAsStream("/notification/templates/" + language + ".properties"));
                 var reader = new InputStreamReader(resource, StandardCharsets.UTF_8)) {
                entries.load(reader);
            } catch (IOException e) { throw new IllegalStateException("Missing built-in mail catalog", e); }
            for (MailPurpose purpose : MailPurpose.values()) {
                if (!purpose.isTemplate()) continue;
                UUID id = id(purpose, language);
                String name = Objects.requireNonNull(entries.getProperty(purpose.name() + ".name"));
                String html = Objects.requireNonNull(entries.getProperty(purpose.name() + ".html"));
                catalog.put(id, new MailTemplate(id, name, purpose.name(), language, "SYSTEM", "Freesia — " + name,
                        html, 1, 1, null, null, null));
            }
        }
        templates = Map.copyOf(catalog);
    }

    private static UUID id(MailPurpose purpose, String language) {
        return UUID.nameUUIDFromBytes(("freesia:notification:template:" + purpose.name() + ":" + language).getBytes(StandardCharsets.UTF_8));
    }
    static void requireKey(MailPurpose purpose, String language) {
        if (purpose == null || !purpose.isTemplate()) throw new ApiException(MailErrorCode.TEMPLATE_INVALID, "PURPOSE");
        if (language == null || !LANGUAGES.contains(language)) throw new ApiException(MailErrorCode.TEMPLATE_INVALID, "LANGUAGE");
    }
    public MailTemplate get(MailPurpose purpose, String language) { requireKey(purpose, language); return templates.get(id(purpose, language)); }
    public Optional<MailTemplate> find(UUID id) { return Optional.ofNullable(templates.get(id)); }
    public Collection<MailTemplate> all() { return templates.values(); }
}
