package com.freesia.system.brand.internal.settings.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequirePermission;
import com.freesia.system.brand.internal.settings.dto.BrandChange;
import com.freesia.system.brand.internal.settings.dto.BrandSettings;
import com.freesia.system.brand.internal.settings.query.BrandQueries;
import com.freesia.system.brand.internal.settings.service.BrandService;
import com.freesia.system.file.api.PublicImages;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@Tag(name = "app.message.openapi.brand.tag")
class BrandController {
    private final BrandService service;
    private final BrandQueries queries;
    private final PublicImages images;
    BrandController(BrandService service, BrandQueries queries, PublicImages images) {
        this.service = service;
        this.queries = queries;
        this.images = images;
    }

    @Operation(summary = "app.message.openapi.brand.public")
    @GetMapping("/api/brand")
    R<BrandSettings> published() { return R.ok(queries.current()); }

    @Operation(summary = "app.message.openapi.brand.image")
    @GetMapping("/api/brand/images/{id}")
    ResponseEntity<byte[]> image(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noCache()).body(images.read(id));
    }

    @Operation(summary = "app.message.openapi.brand.query")
    @RequirePermission(BrandService.READ)
    @GetMapping("/api/settings/brand")
    R<BrandSettings> get(@RequestHeader("Authorization") String token) { return R.ok(service.configured(token)); }

    @Operation(summary = "app.message.openapi.brand.update")
    @RequirePermission(BrandService.EDIT)
    @PutMapping("/api/settings/brand")
    R<BrandSettings> update(@RequestHeader("Authorization") String token, @RequestBody BrandChange change) {
        return R.ok(service.save(token, change));
    }
}
