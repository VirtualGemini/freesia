package com.freesia.system.notification.internal.template.query;

import com.freesia.system.brand.api.ProductNames;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.template.dto.MailTemplate;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;

import static com.freesia.system.notification.internal.template.dto.TemplateErrors.invalid;

/** Program-owned catalog, never a set of editable database rows. IDs depend only on the stable key. */
@Component
@DependsOnDatabaseInitialization
public final class BuiltinTemplates {
    public static final List<String> LANGUAGES = List.of("zh", "en");
    private static final String LAYOUT = """
            <div style="font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#333333;line-height:1.6;"><p style="margin:0;">%s</p></div>""";
    private final Map<UUID, MailTemplate> templates;

    private final ProductNames products;

    public BuiltinTemplates(Flyway flyway, ProductNames products) {
        this.products = products;
        // The immutable catalog ships with V1. Its installation time survives application restarts.
        var installedAt = Arrays.stream(flyway.info().applied())
                .filter(m -> MigrationVersion.fromVersion("1").equals(m.getVersion()) && m.getState().isApplied())
                .findFirst().orElseThrow().getInstalledOn().toInstant();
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
                String body = Objects.requireNonNull(entries.getProperty(purpose.name() + ".body"));
                String html = LAYOUT.formatted(body.replace("\n\n", "<br /><br />"));
                catalog.put(id, new MailTemplate(id, name, purpose.name(), language, "SYSTEM", name,
                        html, 1, 1, null, installedAt, installedAt, List.of()));
            }
        }
        templates = Map.copyOf(catalog);
    }

    private static UUID id(MailPurpose purpose, String language) {
        return UUID.nameUUIDFromBytes(("freesia:notification:template:" + purpose.name() + ":" + language).getBytes(StandardCharsets.UTF_8));
    }
    public static void requireKey(MailPurpose purpose, String language) {
        if (purpose == null || !purpose.isTemplate()) throw invalid("PURPOSE");
        if (language == null || !LANGUAGES.contains(language)) throw invalid("LANGUAGE");
    }
    public MailTemplate get(MailPurpose purpose, String language) {
        requireKey(purpose, language);
        return find(id(purpose, language)).orElseThrow();
    }

    public Optional<MailTemplate> find(UUID id) {
        return Optional.ofNullable(templates.get(id)).map(t -> branded(t, products.forLanguage(t.language())));
    }

    /** Filter and page these definitions before resolving display subjects. */
    Collection<MailTemplate> definitions() {
        return templates.values();
    }

    public Collection<MailTemplate> all() {
        return branded(definitions()).toList();
    }

    Stream<MailTemplate> branded(Collection<MailTemplate> selected) {
        if (selected.isEmpty()) return Stream.empty();
        var names = products.snapshot();
        return selected.stream().map(t -> branded(t, names.forLanguage(t.language())));
    }

    private static MailTemplate branded(MailTemplate t, String product) {
        return new MailTemplate(t.id(), t.name(), t.sendType(), t.language(), t.templateType(), product + " — " + t.name(),
                t.content(), t.enabled(), t.sort(), t.remark(), t.createTime(), t.updateTime(), t.layerNames());
    }
}
