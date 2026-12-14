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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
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
    @PostMapping(value = "/upload", consumes = "application/octet-stream")
    R<FileView> upload(@RequestHeader("Authorization") String token, @RequestParam String name,
                       HttpServletRequest request) throws IOException {
        return R.ok(uploads.save(token, name, request.getInputStream(), request.getContentLengthLong()));
    }
    @RequireAuthenticated
    @GetMapping("/page") R<Page<FileView>> page(@RequestHeader("Authorization") String token,
                                               @ModelAttribute FileQueries.Filter filter) {
        return R.ok(reads.query(token, scope -> files.page(scope, filter)));
    }
    @RequireAuthenticated
    @GetMapping("/get") R<FileView> get(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(reads.query(token, scope -> files.get(id, scope).file()));
    }
    @RequireAuthenticated
    @GetMapping("/types") R<List<String>> types(@RequestHeader("Authorization") String token) {
        return R.ok(reads.query(token, files::types));
    }
    @RequireAuthenticated
    @PutMapping("/visibility") R<Boolean> publish(@RequestHeader("Authorization") String token,
                                                 @RequestBody ManageFiles.Visibility input) {
        return R.ok(commands.publish(token, input));
    }
    @RequireAuthenticated
    @DeleteMapping("/delete") R<Boolean> delete(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(commands.delete(token, id));
    }
    @RequireAuthenticated
    @DeleteMapping("/delete-batch") R<List<ManageFiles.Result>> deleteBatch(@RequestHeader("Authorization") String token,
                                                                         @RequestParam List<UUID> ids) {
        return R.ok(commands.batch(token, ids));
    }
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
