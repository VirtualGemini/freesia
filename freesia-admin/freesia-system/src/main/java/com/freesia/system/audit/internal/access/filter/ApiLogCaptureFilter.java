package com.freesia.system.audit.internal.access.filter;

import com.freesia.system.audit.api.AuditOrigins;
import com.freesia.system.audit.api.AuditRequest;
import com.freesia.system.audit.internal.access.controller.ApiResultCode;
import com.freesia.system.audit.internal.access.dto.ApiAccess;
import com.freesia.system.audit.internal.access.service.ApiLogQueue;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

import java.io.IOException;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 25)
final class ApiLogCaptureFilter extends OncePerRequestFilter {
    private static final Set<String> EXCLUDED = Set.of("/log", "/actuator", "/swagger", "/swagger-ui",
            "/swagger-ui.html", "/v3/api-docs", "/webjars", "/favicon.ico", "/assets", "/static");
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "TRACE");
    private final ApiLogQueue queue;
    private final AuditOrigins origins;

    ApiLogCaptureFilter(ApiLogQueue queue, AuditOrigins origins) {
        this.queue = queue;
        this.origins = origins;
    }

    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        try {
            String path = ServletRequestPathUtils.parse(request).pathWithinApplication().elements().stream()
                    .map(e -> e instanceof PathContainer.PathSegment segment ? segment.valueToMatch() : e.value())
                    .collect(Collectors.joining());
            if (!path.startsWith("/api/") || path.contains("/log/")) return true;
            // Persisting each activity report would recreate a history of user interactions.
            if (path.equals("/api/session/activity")) return true;
            String relative = path.substring(4);
            return EXCLUDED.stream().anyMatch(prefix -> relative.equals(prefix) || relative.startsWith(prefix + "/"));
        } catch (RuntimeException invalid) {
            queue.captureFailed();
            return true;
        }
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Instant started = Instant.now();
        long start = System.nanoTime();
        boolean completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            try {
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                String route = pattern == null ? null : pattern.toString();
                if (route == null || !route.startsWith("/api/") || route.length() > 512) route = "/api/**";
                String method = METHODS.contains(request.getMethod()) ? request.getMethod() : "OTHER";
                long length = request.getContentLengthLong();
                String size = response.getHeader("Content-Length");
                queue.offer(new ApiAccess(AuditRequest.subject(request), origins.from(request), started, method, route,
                        completed ? response.getStatus() : 500, (Integer) request.getAttribute(ApiResultCode.ATTRIBUTE),
                        elapsed, length < 0 ? null : length, size == null ? null : Long.valueOf(size)));
            } catch (RuntimeException ignored) {
                queue.captureFailed();
            }
        }
    }
}
