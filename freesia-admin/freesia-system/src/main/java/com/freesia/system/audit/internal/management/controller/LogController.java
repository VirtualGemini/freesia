package com.freesia.system.audit.internal.management.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.dto.LogOptions;
import com.freesia.system.audit.internal.management.dto.LogPage;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import com.freesia.system.audit.internal.management.service.LogManagement;
import com.freesia.system.audit.internal.operation.dto.OperationObservation;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequireAuthenticated
@RequestMapping("/api/log")
class LogController {
    private final LogManagement logs;
    LogController(LogManagement logs) { this.logs = logs; }

    @GetMapping("/{kind}/list")
    R<LogPage> list(@RequestHeader("Authorization") String token, @PathVariable String kind,
                    @RequestParam Map<String, String> params) {
        return R.ok(logs.list(token, LogKind.from(kind), params));
    }

    @GetMapping("/{kind:login|operation}/filter-options")
    R<LogOptions> options(@RequestHeader("Authorization") String token, @PathVariable String kind) {
        return R.ok(logs.options(token, LogKind.from(kind)));
    }

    @GetMapping("/api/http-statuses")
    R<List<Integer>> statuses(@RequestHeader("Authorization") String token) {
        return R.ok(logs.statuses(token));
    }

    @GetMapping("/{kind}/{id}")
    R<LogRecord.Detail> detail(@RequestHeader("Authorization") String token, @PathVariable String kind, @PathVariable UUID id) {
        return R.ok(logs.detail(token, LogKind.from(kind), id));
    }

    @DeleteMapping("/{kind}/delete-batch")
    R<Integer> delete(@RequestHeader("Authorization") String token, @PathVariable String kind,
                      @RequestParam(required = false) List<UUID> ids) {
        return R.ok(logs.delete(token, LogKind.from(kind), ids));
    }

    @DeleteMapping("/{kind}/clean")
    R<Long> clear(@RequestHeader("Authorization") String token, @PathVariable String kind,
                  @RequestParam Map<String, String> params) {
        return R.ok(logs.clear(token, LogKind.from(kind), params));
    }

    @GetMapping("/operation/observations")
    R<List<OperationObservation>> observations(@RequestHeader("Authorization") String token, @RequestParam UUID targetId) {
        return R.ok(logs.observations(token, targetId));
    }
}
