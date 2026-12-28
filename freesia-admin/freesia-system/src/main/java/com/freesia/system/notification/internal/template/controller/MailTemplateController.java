package com.freesia.system.notification.internal.template.controller;

import com.freesia.common.result.R;
import com.freesia.system.brand.api.ProductNames;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.management.service.MailManagement;
import com.freesia.system.notification.internal.template.dto.*;
import com.freesia.system.notification.internal.template.query.BuiltinTemplates;
import com.freesia.system.notification.internal.template.query.TemplateQueries;
import com.freesia.system.notification.internal.template.service.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "notification.message.openapi.mail-template.tag")
@RequestMapping("/api/mail-template")
@RequireAuthenticated
class MailTemplateController {
    // Sample metadata/preview are used by viewers and both editors. Only the create form loads a starting definition.
    private static final List<String> SAMPLE_ACCESS = List.of(ManageTemplates.QUERY, ManageTemplates.CREATE, ManageTemplates.UPDATE);
    private static final List<String> BUILTIN_ACCESS = List.of(ManageTemplates.QUERY, ManageTemplates.CREATE);
    private final ProductNames products;
    private final MailManagement management;
    private final ManageTemplates commands;
    private final TemplateQueries queries;
    private final BuiltinTemplates builtins;
    MailTemplateController(MailManagement management, ManageTemplates commands, TemplateQueries queries,
                           BuiltinTemplates builtins, ProductNames products) {
        this.products = products;
        this.management = management; this.commands = commands; this.queries = queries; this.builtins = builtins;
    }
    @Operation(summary = "notification.message.openapi.mail-template.page")
    @GetMapping("/page")
    R<Page> page(@RequestHeader("Authorization") String token, @ParameterObject @ModelAttribute TemplateFilter filter) {
        return R.ok(management.read(management.actor(token), ManageTemplates.QUERY, () -> queries.page(filter)));
    }
    @Operation(summary = "notification.message.openapi.mail-template.get")
    @GetMapping("/get")
    R<MailTemplate> get(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(management.read(management.actor(token), ManageTemplates.QUERY, () -> queries.get(id)));
    }
    @Operation(summary = "notification.message.openapi.mail-template.metadata")
    @GetMapping("/metadata")
    R<Metadata> metadata(@RequestHeader("Authorization") String token, java.util.Locale locale) {
        return R.ok(management.readAny(management.actor(token), SAMPLE_ACCESS,
                () -> MailTemplates.metadata(products.forLanguage(locale.getLanguage()))));
    }
    @Operation(summary = "notification.message.openapi.mail-template.builtin")
    @GetMapping("/builtin")
    R<MailTemplate> builtin(@RequestHeader("Authorization") String token, @RequestParam String sendType, @RequestParam String language) {
        return R.ok(management.readAny(management.actor(token), BUILTIN_ACCESS, () -> builtins.get(MailPurpose.require(sendType), language)));
    }
    record Preview(String sendType, String language, String subject, String content) {}
    @Operation(summary = "notification.message.openapi.mail-template.preview")
    @PostMapping("/preview")
    R<RenderedMail> preview(@RequestHeader("Authorization") String token, @RequestBody Preview input) {
        return R.ok(management.readAny(management.actor(token), SAMPLE_ACCESS,
                () -> MailTemplates.preview(MailPurpose.require(input.sendType()), input.language(), input.subject(), input.content(),
                        products.forLanguage(input.language()))));
    }
    @Operation(summary = "notification.message.openapi.mail-template.create")
    @PostMapping("/create")
    R<UUID> create(@RequestHeader("Authorization") String token, @RequestBody TemplateInput input) {
        return R.ok(commands.create(management.actor(token), input, MDC.get("traceId")));
    }
    @Operation(summary = "notification.message.openapi.mail-template.update")
    @PutMapping("/update")
    R<Boolean> update(@RequestHeader("Authorization") String token, @RequestBody TemplateInput input) {
        return R.ok(commands.update(management.actor(token), input, MDC.get("traceId")));
    }
    record Content(UUID id, String content, List<String> layerNames) {}
    @Operation(summary = "notification.message.openapi.mail-template.update-content")
    @PutMapping("/update-content")
    R<Boolean> updateContent(@RequestHeader("Authorization") String token, @RequestBody Content input) {
        return R.ok(commands.updateContent(management.actor(token), input.id(), input.content(), input.layerNames(), MDC.get("traceId")));
    }
    @Operation(summary = "notification.message.openapi.mail-template.enable")
    @PutMapping("/update-enabled")
    R<Boolean> enable(@RequestHeader("Authorization") String token, @RequestParam UUID id, @RequestParam int enabled) {
        return R.ok(commands.enable(management.actor(token), id, enabled, MDC.get("traceId")));
    }
    @Operation(summary = "notification.message.openapi.mail-template.delete")
    @DeleteMapping("/delete")
    R<Boolean> delete(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(commands.delete(management.actor(token), List.of(id), MDC.get("traceId")));
    }
    @Operation(summary = "notification.message.openapi.mail-template.delete-batch")
    @DeleteMapping("/delete-batch")
    R<Boolean> deleteBatch(@RequestHeader("Authorization") String token, @RequestParam List<UUID> ids) {
        return R.ok(commands.delete(management.actor(token), ids, MDC.get("traceId")));
    }
}
