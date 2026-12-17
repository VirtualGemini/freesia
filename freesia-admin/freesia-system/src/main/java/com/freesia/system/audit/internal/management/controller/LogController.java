package com.freesia.system.audit.internal.management.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.dto.LogOptions;
import com.freesia.system.audit.internal.management.dto.LogPage;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import com.freesia.system.audit.internal.management.service.LogManagement;
import com.freesia.system.audit.internal.operation.dto.OperationObservation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@Tag(name = "audit.message.openapi.log.tag")
@RequireAuthenticated
@RequestMapping("/api/log")
class LogController {
    private final LogManagement logs;
    LogController(LogManagement logs) { this.logs = logs; }

    @Operation(summary = "audit.message.openapi.log.list")
    @GetMapping("/{kind}/list")
    R<LogPage> list(@RequestHeader("Authorization") String token, @PathVariable String kind,
                    @RequestParam Map<String, String> params) {
        return R.ok(logs.list(token, LogKind.from(kind), params));
    }

    @Operation(summary = "audit.message.openapi.log.options")
    @GetMapping("/{kind:login|operation}/filter-options")
    R<LogOptions> options(@RequestHeader("Authorization") String token, @PathVariable String kind) {
        return R.ok(logs.options(token, LogKind.from(kind)));
    }

    @Operation(summary = "audit.message.openapi.log.statuses")
    @GetMapping("/api/http-statuses")
    R<List<Integer>> statuses(@RequestHeader("Authorization") String token) {
        return R.ok(logs.statuses(token));
    }

    @Operation(summary = "audit.message.openapi.log.detail")
    @GetMapping("/{kind}/{id}")
    R<LogRecord.Detail> detail(@RequestHeader("Authorization") String token, @PathVariable String kind, @PathVariable UUID id) {
        return R.ok(logs.detail(token, LogKind.from(kind), id));
    }

    @Operation(summary = "audit.message.openapi.log.delete")
    @DeleteMapping("/{kind}/delete-batch")
    R<Integer> delete(@RequestHeader("Authorization") String token, @PathVariable String kind,
                      @RequestParam(required = false) List<UUID> ids) {
        return R.ok(logs.delete(token, LogKind.from(kind), ids));
    }

    @Operation(summary = "audit.message.openapi.log.clear")
    @Parameter(name = "confirm", in = ParameterIn.QUERY, required = true,
            description = "audit.message.openapi.log.confirm", schema = @Schema(type = "string", allowableValues = "true"))
    @DeleteMapping("/{kind}/clean")
    R<Long> clear(@RequestHeader("Authorization") String token, @PathVariable String kind,
                  @Parameter(hidden = true) @RequestParam Map<String, String> params) {
        return R.ok(logs.clear(token, LogKind.from(kind), params));
    }

    @Operation(summary = "audit.message.openapi.log.observations")
    @GetMapping("/operation/observations")
    R<List<OperationObservation>> observations(@RequestHeader("Authorization") String token, @RequestParam UUID targetId) {
        return R.ok(logs.observations(token, targetId));
    }
}
