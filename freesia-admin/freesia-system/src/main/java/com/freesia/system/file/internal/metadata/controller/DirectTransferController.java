package com.freesia.system.file.internal.metadata.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.file.internal.metadata.dto.DirectUploadRequest;
import com.freesia.system.file.internal.metadata.dto.DirectUploadTicket;
import com.freesia.system.file.internal.metadata.dto.FileView;
import com.freesia.system.file.internal.metadata.service.DirectTransfers;
import com.freesia.system.file.internal.storage.dto.SignedLink;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@Tag(name = "file.message.openapi.direct-transfer.tag")
@RequireAuthenticated
@RequestMapping("/api/file")
class DirectTransferController {
    private final DirectTransfers transfers;
    DirectTransferController(DirectTransfers transfers) { this.transfers = transfers; }

    @Operation(summary = "file.message.openapi.direct-transfer.available")
    @GetMapping("/direct/available") R<Boolean> available(@RequestHeader("Authorization") String token) {
        return R.ok(transfers.available(token));
    }
    @Operation(summary = "file.message.openapi.direct-transfer.apply")
    @PostMapping("/direct") R<DirectUploadTicket> apply(@RequestHeader("Authorization") String token,
            @RequestBody DirectUploadRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return R.ok(transfers.apply(token, request));
    }
    @Operation(summary = "file.message.openapi.direct-transfer.complete")
    @ApiResponse(responseCode = "200", description = "OK", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "file.message.openapi.missing",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiError")))
    @ApiResponse(responseCode = "409", description = "file.message.openapi.conflict",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiError")))
    @ApiResponse(responseCode = "410", description = "file.message.openapi.expired",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiError")))
    @ApiResponse(responseCode = "413", ref = "#/components/responses/Error413")
    @ApiResponse(responseCode = "502", ref = "#/components/responses/Error502")
    @ApiResponse(responseCode = "503", ref = "#/components/responses/Error503")
    @PostMapping("/direct/complete") R<FileView> complete(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(transfers.complete(token, id));
    }
    @Operation(summary = "file.message.openapi.direct-transfer.download")
    @PostMapping("/signed-download") R<SignedLink> download(@RequestHeader("Authorization") String token,
            @RequestParam UUID id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return R.ok(transfers.download(token, id));
    }
}
