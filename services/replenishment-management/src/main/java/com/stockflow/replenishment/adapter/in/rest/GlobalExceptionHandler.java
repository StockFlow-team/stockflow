package com.stockflow.replenishment.adapter.in.rest;

import com.stockflow.replenishment.domain.exception.SuggestionFinishedException;
import com.stockflow.replenishment.domain.exception.SuggestionNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = ReplenishmentController.class)
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler
    public ResponseEntity<ApiError> notFound(SuggestionNotFoundException exception, HttpServletRequest request) {
        return ResponseEntity.status(404).body(ApiError.of("SUGGESTION_NOT_FOUND", exception.getMessage(), request));
    }

    @ExceptionHandler
    public ResponseEntity<ApiError> finished(SuggestionFinishedException exception, HttpServletRequest request) {
        return ResponseEntity.status(409).body(ApiError.of("SUGGESTION_FINISHED", exception.getMessage(), request));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            HandlerMethodValidationException.class})
    public ResponseEntity<ApiError> invalid(HttpServletRequest request) {
        return ResponseEntity.badRequest().body(ApiError.of("INVALID_REQUEST",
                "Request body or parameters are invalid", request));
    }

    @ExceptionHandler(TransientDataAccessException.class)
    public ResponseEntity<ApiError> unavailable(HttpServletRequest request) {
        return ResponseEntity.status(503).body(ApiError.of("DATABASE_TEMPORARILY_UNAVAILABLE",
                "Storage is temporarily unavailable", request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unexpected(Exception exception, HttpServletRequest request) {
        var error = ApiError.of("INTERNAL_ERROR", "An unexpected error occurred", request);
        log.error("Replenishment request failed ({}) [{}]", exception.getClass().getSimpleName(),
                error.correlationId());
        return ResponseEntity.internalServerError().body(error);
    }
}
