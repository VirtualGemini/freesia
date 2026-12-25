package com.freesia.system.audit.internal.management.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.freesia.system.audit.api.OperationContext;
import com.freesia.system.audit.internal.location.service.LocationLocalizer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Public projection only. Each log type includes exactly one set of event-specific fields. */
public record LogRecord(UUID id, UUID accountId, String username, UUID organizationId, String sessionId,
                        String traceId, int result, String clientIp, String countryName, String provinceName,
                        String cityName, @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, LocationLocalizer.Names> locationI18n,
                        String isp, String countryCode, String browser, String os, String deviceType,
                        Instant createTime, @JsonUnwrapped Event event) {
    public record Detail(@JsonUnwrapped LogRecord summary, String userAgent,
                         @JsonInclude(JsonInclude.Include.NON_NULL) OperationContext operationContext) {}

    public sealed interface Event { Instant time(); }

    public record Login(Instant eventTime, String eventType, String loginMethod, String stage, String outcomeCode)
            implements Event {
        public Instant time() { return eventTime; }
    }

    @Schema(name = "ApiAccessEvent")
    public record Access(Instant apiTime, String requestMethod, String requestUri, int httpStatus, Integer businessCode,
                         long costTimeMs, Long requestSize, Long responseSize) implements Event {
        public Instant time() { return apiTime; }
    }

    public record Operation(Instant operationTime, String moduleName, String actionName, String operationType,
                            String targetType, String targetId, String outcomeCode, UUID correlationId, Long costTimeMs,
                            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean systemActor) implements Event {
        public Instant time() { return operationTime; }
    }
}
