package com.freesia.system.audit.internal.operation.service;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.concurrent.TimeUnit;

/** Duration up to the synchronous audit event. Background work has no controller start time. */
public final class OperationTimer implements HandlerInterceptor {
    private static final String START = OperationTimer.class.getName() + ".start";

    @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (request.getAttribute(START) == null) request.setAttribute(START, System.nanoTime());
        return true;
    }

    static Long elapsed(HttpServletRequest request) {
        if (request == null || !(request.getAttribute(START) instanceof Long start)) return null;
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
