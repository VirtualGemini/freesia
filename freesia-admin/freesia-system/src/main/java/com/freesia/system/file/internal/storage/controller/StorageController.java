package com.freesia.system.file.internal.storage.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.file.internal.management.dto.Page;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import com.freesia.system.file.internal.storage.service.StorageSettings;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@Tag(name = "file.message.openapi.storage.tag")
@RequireAuthenticated
@RequestMapping("/api/file-config")
class StorageController {
    private final StorageSettings settings;
    private final StorageQueries queries;
    StorageController(StorageSettings settings, StorageQueries queries) {
        this.settings = settings; this.queries = queries;
    }
    @Operation(summary = "file.message.openapi.storage.types")
    @GetMapping("/supported-storages") R<Set<Integer>> types(@RequestHeader("Authorization") String token) {
        return R.ok(settings.supported(token));
    }
    @Operation(summary = "file.message.openapi.storage.page")
    @GetMapping("/page") R<Page<StorageQueries.View>> page(@RequestHeader("Authorization") String token,
                                                       @ParameterObject @ModelAttribute StorageQueries.Filter filter) {
        return R.ok(settings.read(token, () -> queries.page(filter)));
    }
    @Operation(summary = "file.message.openapi.storage.get")
    @GetMapping("/get") R<StorageQueries.View> get(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(settings.read(token, () -> queries.get(id)));
    }
    @Operation(summary = "file.message.openapi.storage.create")
    @PostMapping("/create") R<UUID> create(@RequestHeader("Authorization") String token, @RequestBody StorageSettings.Input input) {
        return R.ok(settings.create(token, input));
    }
    @Operation(summary = "file.message.openapi.storage.edit")
    @PutMapping("/update") R<Boolean> edit(@RequestHeader("Authorization") String token, @RequestBody StorageSettings.Input input) {
        return R.ok(settings.update(token, input));
    }
    @Operation(summary = "file.message.openapi.storage.enabled")
    @PutMapping("/update-enabled") R<Boolean> enabled(@RequestHeader("Authorization") String token, @RequestParam UUID id,
                                                     @RequestParam int enabled) {
        return R.ok(settings.enabled(token, id, enabled));
    }
    @Operation(summary = "file.message.openapi.storage.master")
    @PutMapping("/update-master") R<Boolean> master(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(settings.makeDefault(token, id));
    }
    @Operation(summary = "file.message.openapi.storage.test")
    @PostMapping("/test") R<Boolean> test(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(settings.test(token, id));
    }
    @Operation(summary = "file.message.openapi.storage.delete")
    @DeleteMapping("/delete") R<Boolean> delete(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(settings.delete(token, List.of(id)));
    }
    @Operation(summary = "file.message.openapi.storage.batch")
    @DeleteMapping("/delete-batch") R<Boolean> batch(@RequestHeader("Authorization") String token, @RequestParam List<UUID> ids) {
        return R.ok(settings.delete(token, ids));
    }
}
