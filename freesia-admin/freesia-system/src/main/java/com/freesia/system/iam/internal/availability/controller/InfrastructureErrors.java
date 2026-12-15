package com.freesia.system.iam.internal.availability.controller;

import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.result.R;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.framework.web.error.ErrorMessages;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Infrastructure errors are never converted to authentication denial or leaked SQL/connection text. */
@RestControllerAdvice
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Order(Ordered.HIGHEST_PRECEDENCE)
class InfrastructureErrors {
    private final RuntimeLogMessages logs;
    private final ErrorMessages messages;
    InfrastructureErrors(ErrorMessages messages, RuntimeLogMessages logs) {
        this.logs = logs;
        this.messages = messages;
    }
    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class, TransactionTimedOutException.class})
    ResponseEntity<R<Void>> unavailable(RuntimeException failure) {
        org.slf4j.LoggerFactory.getLogger(InfrastructureErrors.class).error(
                logs.resolve("iam.message.log.auth-unavailable", failure.getClass().getSimpleName()));
        var error = CommonErrorCode.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(503).body(R.fail(error.code(),
                messages.resolve(error, null, LocaleContextHolder.getLocale())));
    }
}
