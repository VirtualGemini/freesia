package com.freesia.system.file.internal.metadata.controller;

import com.freesia.common.error.ApiException;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.file.internal.management.dto.Page;
import com.freesia.system.file.internal.metadata.dto.FileView;
import com.freesia.system.file.internal.metadata.query.FileQueries;
import com.freesia.system.file.internal.metadata.service.FileReads;
import com.freesia.system.file.internal.metadata.service.ManageFiles;
import com.freesia.system.file.internal.metadata.service.FileUploads;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@Tag(name = "file.message.openapi.file.tag")
@RequestMapping("/api/file")
class FileController {
    private final FileReads reads;
    private final FileQueries files;
    private final FileUploads uploads;

    private final ManageFiles commands;
    FileController(FileReads reads, FileQueries files, FileUploads uploads, ManageFiles commands) {
        this.commands = commands;
        this.reads = reads; this.files = files; this.uploads = uploads;
    }
    @RequireAuthenticated
    @Operation(summary = "file.message.openapi.file.upload")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content =
            @Content(mediaType = "application/octet-stream", schema = @Schema(type = "string", format = "binary")))
    @PostMapping(value = "/upload", consumes = "application/octet-stream")
    R<FileView> upload(@RequestHeader("Authorization") String token, @RequestParam String name,
                       HttpServletRequest request) throws IOException {
        return R.ok(uploads.save(token, name, request.getInputStream(), request.getContentLengthLong()));
    }
    @RequireAuthenticated
    @Operation(summary = "file.message.openapi.file.page")
    @GetMapping("/page") R<Page<FileView>> page(@RequestHeader("Authorization") String token,
                                               @ParameterObject @ModelAttribute FileQueries.Filter filter) {
        return R.ok(reads.query(token, scope -> files.page(scope, filter)));
    }
    @RequireAuthenticated
    @Operation(summary = "file.message.openapi.file.get")
    @ApiResponse(responseCode = "200", description = "OK", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "file.message.openapi.missing",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiError")))
    @GetMapping("/get") R<FileView> get(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(reads.query(token, scope -> files.get(id, scope).file()));
    }
    @RequireAuthenticated
    @Operation(summary = "file.message.openapi.file.types")
    @GetMapping("/types") R<List<String>> types(@RequestHeader("Authorization") String token) {
        return R.ok(reads.query(token, files::types));
    }
    @RequireAuthenticated
    @Operation(summary = "file.message.openapi.file.publish")
    @PutMapping("/visibility") R<Boolean> publish(@RequestHeader("Authorization") String token,
                                                 @RequestBody ManageFiles.Visibility input) {
        return R.ok(commands.publish(token, input));
    }
    @RequireAuthenticated
    @Operation(summary = "file.message.openapi.file.delete")
    @DeleteMapping("/delete") R<Boolean> delete(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(commands.delete(token, id));
    }
    @RequireAuthenticated
    @Operation(summary = "file.message.openapi.file.delete-batch")
    @DeleteMapping("/delete-batch") R<List<ManageFiles.Result>> deleteBatch(@RequestHeader("Authorization") String token,
                                                                         @RequestParam List<UUID> ids) {
        return R.ok(commands.batch(token, ids));
    }
    @Operation(summary = "file.message.openapi.file.download",
            description = "file.message.openapi.file.download-description")
    @ApiResponse(responseCode = "200", content = {
            @Content(mediaType = "application/octet-stream", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "image/gif", schema = @Schema(type = "string", format = "binary"))})
    @ApiResponse(responseCode = "302", description = "Found")
    @GetMapping("/download")
    void download(@RequestHeader(value = "Authorization", required = false) String token, @RequestParam UUID id,
                  @RequestParam(defaultValue = "false") boolean preview, HttpServletRequest request,
                  HttpServletResponse response) throws IOException {
        FileQueries.Entry entry;
        try {
            entry = reads.download(token, id);
        } catch (ApiException failure) {
            // An address-bar request cannot carry the app's in-memory access token. Only the app
            // can restore the login; the subsequent API request must pass the usual download check.
            if (token != null || preview || failure.errorCode().httpStatus() != 401 || !documentRequest(request)) {
                throw failure;
            }
            response.setStatus(HttpServletResponse.SC_FOUND);
            response.setHeader("Cache-Control", "private, no-store");
            response.setHeader("Location", "/#/?download=" + id);
            return;
        }
        try (var stream = reads.open(entry)) {
            var file = entry.file();
            boolean inline = preview && Set.of("image/png", "image/jpeg", "image/gif").contains(file.type());
            var disposition = inline ? ContentDisposition.inline() : ContentDisposition.attachment();
            response.setHeader("Content-Disposition", disposition.filename(file.name(), StandardCharsets.UTF_8).build().toString());
            response.setHeader("Cache-Control", "private, no-store");
            response.setContentType(inline ? file.type() : "application/octet-stream");
            response.setContentLengthLong(file.size());
            stream.transferTo(response.getOutputStream());
        }
    }

    private static boolean documentRequest(HttpServletRequest request) {
        String mode = request.getHeader("Sec-Fetch-Mode");
        String destination = request.getHeader("Sec-Fetch-Dest");
        if (mode == null && destination == null) {
            return request.getHeader("Accept") != null && request.getHeader("Accept").startsWith("text/html");
        }
        return "navigate".equals(mode) && "document".equals(destination);
    }
}
