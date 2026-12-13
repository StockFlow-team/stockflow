package com.stockflow.expiration.adapter.in.rest;

import com.stockflow.expiration.domain.exception.ExpirationException;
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

@RestControllerAdvice(assignableTypes = ExpirationController.class)
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler
    public ResponseEntity<ApiError> domain(ExpirationException exception, HttpServletRequest request) {
        int status = switch (exception.getCode()) {
            case PRODUCT_NOT_FOUND, BATCH_NOT_FOUND -> 404;
            case INACTIVE_PRODUCT, DUPLICATE_BATCH, CLOSED_BATCH -> 409;
            case CATALOG_UNAVAILABLE -> 503;
            case CATALOG_ACCESS_DENIED -> 403;
            case UNAUTHENTICATED -> 401;
        };
        var response = ResponseEntity.status(status);
        if (status == 401) response.header("WWW-Authenticate", "Bearer");
        return response.body(ApiError.of(exception.getCode().name(), exception.getMessage(), request));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            HandlerMethodValidationException.class})
    public ResponseEntity<ApiError> invalid(HttpServletRequest request) {
        return ResponseEntity.badRequest().body(ApiError.of("INVALID_REQUEST",
                "Request body, dates or parameters are invalid", request));
    }

    @ExceptionHandler(TransientDataAccessException.class)
    public ResponseEntity<ApiError> unavailable(HttpServletRequest request) {
        return ResponseEntity.status(503).body(ApiError.of("DATABASE_TEMPORARILY_UNAVAILABLE",
                "Storage is temporarily unavailable", request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unexpected(Exception exception, HttpServletRequest request) {
        var error = ApiError.of("INTERNAL_ERROR", "An unexpected error occurred", request);
        log.error("Expiration request failed ({}) [{}]", exception.getClass().getSimpleName(), error.correlationId());
        return ResponseEntity.internalServerError().body(error);
    }
}
