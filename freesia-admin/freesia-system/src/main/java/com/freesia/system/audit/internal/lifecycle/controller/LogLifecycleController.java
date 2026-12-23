package com.freesia.system.audit.internal.lifecycle.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.*;
import com.freesia.system.audit.internal.lifecycle.service.ArchiveService;
import com.freesia.system.audit.internal.management.dto.LogKind;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springdoc.core.annotations.ParameterObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@Tag(name = "audit.message.openapi.log.tag")
@RequireAuthenticated
class LogLifecycleController {
    private final ArchiveService service;
    LogLifecycleController(ArchiveService service) { this.service = service; }

    record LogRetentionChange(Integer retentionDays) {}
    record LogCleanupChange(Integer cleanupDays, Boolean cleanupEnabled) {}
    record ArchiveDestinationChange(UUID configId, Boolean autoArchive) {}
    record CreateLogArchive(String kind, LocalDateTime from, LocalDateTime to, String deviceTimeZone, UUID configId) {}

    @Operation(summary = "audit.message.openapi.log.settings")
    @GetMapping("/api/settings/log")
    R<LogSettings> settings(@RequestHeader("Authorization") String token) { return R.ok(service.settings(token)); }

    @Operation(summary = "audit.message.openapi.log.retention")
    @PutMapping("/api/settings/log/retention")
    R<Boolean> retention(@RequestHeader("Authorization") String token, @RequestBody LogRetentionChange settings) {
        return R.ok(service.retention(token, settings.retentionDays()));
    }
    @Operation(summary = "audit.message.openapi.log.cleanup")
    @PutMapping("/api/settings/log/cleanup")
    R<Boolean> cleanup(@RequestHeader("Authorization") String token, @RequestBody LogCleanupChange settings) {
        return R.ok(service.cleanup(token, settings.cleanupDays(), settings.cleanupEnabled()));
    }
    @Operation(summary = "audit.message.openapi.log.destination")
    @PutMapping("/api/settings/log/archive")
    R<Boolean> destination(@RequestHeader("Authorization") String token, @RequestBody ArchiveDestinationChange settings) {
        return R.ok(service.destination(token, settings.configId(), settings.autoArchive()));
    }
    @Operation(summary = "audit.message.openapi.log.preview")
    @GetMapping("/api/log/archives/preview")
    R<ArchivePreview> preview(@RequestHeader("Authorization") String token, @RequestParam String kind,
                              @ParameterObject @ModelAttribute ArchivePeriod period) {
        return R.ok(service.preview(token, LogKind.from(kind), period));
    }
    @Operation(summary = "audit.message.openapi.log.create")
    @PostMapping("/api/log/archives")
    R<UUID> create(@RequestHeader("Authorization") String token, @RequestBody CreateLogArchive request) {
        return R.ok(service.create(token, LogKind.from(request.kind()),
                new ArchivePeriod(request.from(), request.to(), request.deviceTimeZone()), request.configId()));
    }
    @Operation(summary = "audit.message.openapi.log.archives")
    @GetMapping("/api/log/archives")
    R<ArchivePage> list(@RequestHeader("Authorization") String token, @ParameterObject @ModelAttribute ArchiveFilter filter) {
        return R.ok(service.list(token, filter));
    }
    @Operation(summary = "audit.message.openapi.log.archive")
    @GetMapping("/api/log/archives/{id}")
    R<ArchiveDetail> detail(@RequestHeader("Authorization") String token, @PathVariable UUID id) {
        return R.ok(service.detail(token, id));
    }
    @Operation(summary = "audit.message.openapi.log.retry")
    @PostMapping("/api/log/archives/{id}/retry")
    R<Boolean> retry(@RequestHeader("Authorization") String token, @PathVariable UUID id) {
        return R.ok(service.retry(token, id));
    }
    @Operation(summary = "audit.message.openapi.log.download")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/zip",
            schema = @Schema(type = "string", format = "binary")))
    @GetMapping("/api/log/archives/{id}/download")
    void download(@RequestHeader("Authorization") String token, @PathVariable UUID id, @RequestParam int part,
                  HttpServletResponse response) throws IOException {
        byte[] bytes = service.download(token, id, part);
        response.setHeader("Content-Disposition", "attachment; filename=\"" + id + "-" + part + ".zip\"");
        response.setHeader("Cache-Control", "private, no-store");
        response.setContentType("application/zip");
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }
}
