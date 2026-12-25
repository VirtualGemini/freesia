package com.freesia.system.notification.internal.template.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.MailInputError;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.management.service.MailManagement;
import com.freesia.system.notification.internal.template.dto.MailTemplate;
import com.freesia.system.notification.internal.template.dto.TemplateInput;
import com.freesia.system.notification.internal.template.mapper.TemplateWrites;
import com.freesia.system.notification.internal.template.query.BuiltinTemplates;
import com.freesia.system.notification.internal.template.query.TemplateQueries;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

/** Original create/update/enable/delete flows, with program-owned defaults and the authorized PostgreSQL write boundary. */
@Service
public final class ManageTemplates {
    public static final String QUERY = "system:mail-template:query", CREATE = "system:mail-template:create", UPDATE = "system:mail-template:update",
            DELETE = "system:mail-template:delete", ENABLE = "system:mail-template:enable", EDITOR = "system:mail-template:editor";
    private static final String TARGET = "mail-template";
    private final MailManagement management;
    private final TemplateQueries queries;
    private final TemplateWrites writes;
    private final BuiltinTemplates builtins;
    private final JsonMapper json;
    public ManageTemplates(MailManagement management, TemplateQueries queries, TemplateWrites writes, BuiltinTemplates builtins, JsonMapper json) {
        this.json = json;
        this.management = management; this.queries = queries; this.writes = writes; this.builtins = builtins;
    }
    public UUID create(UUID actor, TemplateInput input, String trace) {
        return management.write(actor, CREATE, TARGET, null, trace, () -> {
            if (input.id != null) {
                if (builtins.find(input.id).isPresent()) throw new ApiException(MailErrorCode.TEMPLATE_READ_ONLY);
                throw new ApiException(MailInputError.INVALID_INPUT);
            }
            var template = definition(actor, input, null);
            if (template.enabled() == 1) {
                management.require(actor, ENABLE);
                writes.disableSiblings(template.sendType(), template.language(), null);
            }
            return writes.create(template, management.creator(actor), json.writeValueAsString(template.layerNames()));
        });
    }
    public boolean update(UUID actor, TemplateInput input, String trace) {
        return management.write(actor, UPDATE, TARGET, input.id == null ? null : input.id.toString(), trace, () -> {
            MailTemplate existing = writable(input.id);
            MailTemplate template = definition(actor, input, existing);
            if (template.enabled() != existing.enabled()) {
                management.require(actor, ENABLE);
                if (template.enabled() == 1) writes.disableSiblings(template.sendType(), template.language(), template.id());
            }
            changed(writes.change(template));
            return true;
        });
    }
    public boolean updateContent(UUID actor, UUID id, String content, List<String> layerNames, String trace) {
        return management.write(actor, EDITOR, TARGET, Objects.toString(id, null), trace, () -> {
            var template = writable(id);
            MailTemplates.preview(MailPurpose.require(template.sendType()), template.language(), template.subject(), content);
            // Older clients carry no layer metadata. Never attach their replaced HTML to stale names.
            var names = layerNames != null ? layerNames : content.equals(template.content()) ? template.layerNames() : List.<String>of();
            if (names.size() > content.length() || names.stream().anyMatch(name -> name == null || name.length() > 120
                    || name.chars().anyMatch(Character::isISOControl)))
                throw new ApiException(MailInputError.INVALID_INPUT);
            changed(writes.changeContent(id, content, json.writeValueAsString(names)));
            return true;
        });
    }
    public boolean enable(UUID actor, UUID id, int enabled, String trace) {
        return management.write(actor, ENABLE, TARGET, id.toString(), trace, () -> {
            MailTemplate existing = writable(id);
            if (flag(enabled) == 1) {
                MailTemplates.preview(MailPurpose.require(existing.sendType()), existing.language(), existing.subject(), existing.content());
                writes.disableSiblings(existing.sendType(), existing.language(), id);
            }
            changed(writes.setEnabled(id, enabled == 1));
            return true;
        });
    }
    public boolean delete(UUID actor, List<UUID> ids, String trace) {
        return management.write(actor, DELETE, TARGET, ids.size() == 1 ? ids.getFirst().toString() : null, trace, () -> {
            if (ids.isEmpty()) throw new ApiException(MailInputError.INVALID_INPUT);
            var targets = new LinkedHashSet<>(ids);
            targets.forEach(this::writable);
            targets.forEach(id -> changed(writes.delete(id)));
            return true;
        });
    }
    private MailTemplate writable(UUID id) {
        MailTemplate existing = queries.get(id);
        if ("SYSTEM".equals(existing.templateType())) throw new ApiException(MailErrorCode.TEMPLATE_READ_ONLY);
        return existing;
    }
    private MailTemplate definition(UUID actor, TemplateInput input, MailTemplate existing) {
        if ("SYSTEM".equals(input.templateType)) throw new ApiException(MailErrorCode.TEMPLATE_READ_ONLY);
        if (input.templateType != null && !"CUSTOM".equals(input.templateType) || input.type != null && !input.type.equals(input.sendType))
            throw new ApiException(MailInputError.INVALID_INPUT);
        MailPurpose purpose = MailPurpose.require(input.sendType);
        BuiltinTemplates.requireKey(purpose, input.language);
        if (existing != null && (!existing.sendType().equals(input.sendType) || !existing.language().equals(input.language)))
            throw new ApiException(MailErrorCode.TEMPLATE_IMMUTABLE);
        if (!TemplateVariables.hasText(input.name) || input.name.codePointCount(0, input.name.length()) > 120)
            throw new ApiException(MailInputError.INVALID_INPUT);
        if (queries.nameExists(input.name, input.id)) throw new ApiException(MailErrorCode.TEMPLATE_TAKEN);
        var base = existing == null ? builtins.get(purpose, input.language) : existing;
        String subject = input.subjectOr(base.subject());
        String content;
        List<String> names = List.of();
        if (input.copyFromId != null) {
            if (existing != null) throw new ApiException(MailInputError.INVALID_INPUT);
            management.require(actor, QUERY);
            var source = queries.get(input.copyFromId);
            content = source.content();
            names = source.layerNames();
        } else {
            content = input.contentOr(base.content());
            if (!Objects.equals(content, base.content())) management.require(actor, EDITOR);
        }
        String remark = input.remarkOr(existing == null ? null : existing.remark());
        if (remark != null && remark.codePointCount(0, remark.length()) > 500) throw new ApiException(MailInputError.INVALID_INPUT);
        int enabled = input.enabled == null ? (existing == null ? 0 : existing.enabled()) : flag(input.enabled);
        MailTemplates.preview(purpose, input.language, subject, content); // validate even disabled official saves
        return new MailTemplate(input.id, input.name, input.sendType, input.language, "CUSTOM", subject, content, enabled,
                input.sort == null ? (existing == null ? 1 : existing.sort()) : input.sort, remark, null, null, names);
    }
    private static int flag(int value) { if (value != 0 && value != 1) throw new ApiException(MailInputError.INVALID_INPUT); return value; }
    private static void changed(int count) { if (count != 1) throw new ApiException(MailErrorCode.TEMPLATE_MISSING); }
}
