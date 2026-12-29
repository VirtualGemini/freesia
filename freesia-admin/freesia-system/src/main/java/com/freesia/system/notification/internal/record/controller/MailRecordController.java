package com.freesia.system.notification.internal.record.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailResult.Result;
import com.freesia.system.notification.internal.management.service.MailManagement;
import com.freesia.system.notification.internal.record.dto.MailRecord;
import com.freesia.system.notification.internal.record.query.MailRecordQueries;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.UUID;

@RestController
@Tag(name = "notification.message.openapi.mail-record.tag")
@RequireAuthenticated
@RequestMapping("/api/mail-record")
class MailRecordController {
    private static final String VIEW = "system:mail-record:query";
    private final MailManagement management;
    private final MailRecordQueries queries;
    MailRecordController(MailManagement management, MailRecordQueries queries) {
        this.management = management; this.queries = queries;
    }

    @Operation(summary = "notification.message.openapi.mail-record.page")
    @GetMapping("/page")
    R<MailRecord.Page> page(@RequestHeader("Authorization") String token, @RequestParam(defaultValue="1") int page,
                            @RequestParam(defaultValue="20") int size, @RequestParam(required=false) Instant from,
                            @RequestParam(required=false) Instant to, @RequestParam(required=false) MailPurpose purpose,
                            @RequestParam(required=false) UUID accountId, @RequestParam(required=false) Result result,
                            @RequestParam(required=false) String cursor) {
        return R.ok(management.read(management.actor(token), VIEW,
                () -> queries.page(page, size, from, to, purpose, accountId, result, cursor)));
    }

    @Operation(summary = "notification.message.openapi.mail-record.get")
    @GetMapping("/get")
    R<MailRecord.Detail> get(@RequestHeader("Authorization") String token, @RequestParam UUID id) {
        return R.ok(management.read(management.actor(token), VIEW, () -> queries.detail(id)));
    }
}
