package com.freesia.system.file.internal.metadata.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.file.internal.metadata.dto.DirectUploadRequest;
import com.freesia.system.file.internal.metadata.dto.DirectUploadTicket;
import com.freesia.system.file.internal.metadata.dto.FileView;
import com.freesia.system.file.internal.metadata.service.DirectTransfers;
import com.freesia.system.file.internal.storage.dto.SignedLink;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequireAuthenticated
@RequestMapping("/api/file")
class DirectTransferController {
    private final DirectTransfers transfers;
    DirectTransferController(DirectTransfers transfers) { this.transfers = transfers; }

    @GetMapping("/direct/available") R<Boolean> available(@RequestHeader("Authorization") String token) {
        return R.ok(transfers.available(token));
    }
    @PostMapping("/direct") R<DirectUploadTicket> apply(@RequestHeader("Authorization") String token,
            @RequestBody DirectUploadRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return R.ok(transfers.apply(token, request));
    }
    @PostMapping("/direct/complete") R<FileView> complete(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(transfers.complete(token, id));
    }
    @PostMapping("/signed-download") R<SignedLink> download(@RequestHeader("Authorization") String token,
            @RequestParam UUID id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return R.ok(transfers.download(token, id));
    }
}
