package com.freesia.framework.web.error;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.error.ErrorCode;
import com.freesia.common.result.R;
import com.freesia.framework.web.RuntimeLogMessages;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Renders every failure as {@link R} with a matching HTTP status. Runs last so that more specific
 * advices, such as the security starter's, are consulted first.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final RuntimeLogMessages logs;
    private final ErrorMessages messages;

    public GlobalExceptionHandler(ErrorMessages messages, RuntimeLogMessages logs) {
        this.logs = logs;
        this.messages = messages;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<R<Void>> handleApiException(ApiException exception, HttpServletRequest request) {
        ErrorCode code = exception.errorCode();
        String reason = code.i18nKey();
        // Nested translation keys identify the failed rule without logging message content or inputs.
        for (Object arg : exception.args()) {
            if (!(arg instanceof MessageSourceResolvable localized)) continue;
            String[] keys = localized.getCodes();
            if (keys != null && keys.length == 1 && keys[0] != null && keys[0].matches("[a-z]+[.]message[.][a-z0-9.-]+")) {
                reason += ":" + keys[0];
            }
        }
        log.warn(logs.resolve("common.message.log.rejected", request.getMethod(), route(request),
                Integer.toString(code.code()), reason));
        String message = messages.resolve(code, exception.args(), LocaleContextHolder.getLocale());
        return ResponseEntity.status(code.httpStatus()).body(R.fail(code.code(), message));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<R<Void>> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error("{}: {}", logs.resolve("common.message.log.failed", request.getMethod(), route(request)),
                diagnostic(exception));
        return ResponseEntity.internalServerError().body(R.fail(CommonErrorCode.INTERNAL_ERROR.code(), describe(HttpStatus.INTERNAL_SERVER_ERROR)));
    }

    /** Spring MVC's own exceptions (binding, validation, 404, 405, ...) arrive here with their status. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String message = null;
        if (!status.is5xxServerError()) {
            message = switch (exception) {
                case MethodArgumentNotValidException invalid -> join(invalid.getBindingResult().getAllErrors());
                case HandlerMethodValidationException invalid -> join(invalid.getAllErrors());
                default -> null;
            };
        }
        if (message == null || message.isBlank()) {
            message = describe(status);
        }
        if (status.is5xxServerError()) {
            log.error("{}: {}", logs.resolve("common.message.log.status", Integer.toString(status.value())), diagnostic(exception));
        }
        if (status.is4xxClientError()) {
            log.warn(logs.resolve("common.message.log.http-rejected", Integer.toString(status.value()),
                    exception.getClass().getSimpleName()));
        }
        var responseHeaders = new HttpHeaders();
        responseHeaders.putAll(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_JSON);
        return super.handleExceptionInternal(exception, R.fail(status.value(), message), responseHeaders, status, request);
    }

    // Log the route template, exception types and origin, not user-controlled paths, error
    // messages or request bodies. A driver or a remote service may embed secrets in a message.
    private static String route(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern == null ? "-" : pattern.toString();
    }

    private static String diagnostic(Throwable failure) {
        var summary = new java.util.StringJoiner(" <- ");
        for (int depth = 0; failure != null && depth < 8; depth++, failure = failure.getCause()) {
            var frames = failure.getStackTrace();
            String origin = frames.length == 0 ? "" : " @ " + frames[0];
            summary.add(failure.getClass().getName() + origin);
        }
        return summary.toString();
    }

    private String describe(HttpStatusCode status) {
        return CommonErrorCode.ofStatus(status.value())
                .map(code -> messages.resolve(code, null, LocaleContextHolder.getLocale()))
                .orElseGet(() -> messages.resolve(CommonErrorCode.INTERNAL_ERROR, null, LocaleContextHolder.getLocale()));
    }

    private static String join(List<? extends MessageSourceResolvable> errors) {
        return errors.stream()
                .filter(error -> !(error instanceof FieldError field) || !field.isBindingFailure())
                .map(MessageSourceResolvable::getDefaultMessage)
                .filter(Objects::nonNull)
                .filter(message -> !message.matches(".*\\{[\\w.-]+}.*"))
                .distinct()
                .collect(Collectors.joining("; "));
    }
}
