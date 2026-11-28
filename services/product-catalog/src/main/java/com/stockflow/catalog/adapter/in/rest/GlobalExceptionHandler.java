
package com.stockflow.catalog.adapter.in.rest;

import com.stockflow.catalog.domain.exception.CatalogException;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.stream.Collectors;

@RestControllerAdvice(assignableTypes = ProductController.class)
public class GlobalExceptionHandler {

    private static final Logger log =
            LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(CatalogException.class)
    public ResponseEntity<ApiError> handleCatalogException(
            CatalogException exception,
            HttpServletRequest request
    ) {
        HttpStatus status = switch (exception.getCode()) {
            case PRODUCT_NOT_FOUND -> HttpStatus.NOT_FOUND;

            case DUPLICATE_SKU,
                 INACTIVE_PRODUCT,
                 CONCURRENT_MODIFICATION -> HttpStatus.CONFLICT;
        };

        return ResponseEntity.status(status).body(
                ApiError.of(
                        exception.getCode().name(),
                        exception.getMessage(),
                        request
                )
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleInvalidArgument(
            IllegalArgumentException exception,
            HttpServletRequest request
    ) {
        return ResponseEntity.badRequest().body(
                ApiError.of(
                        "INVALID_ARGUMENT",
                        exception.getMessage(),
                        request
                )
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(
            MethodArgumentNotValidException exception,
            HttpServletRequest request
    ) {
        String description = exception.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> error.getField()
                        + ": "
                        + error.getDefaultMessage())
                .distinct()
                .collect(Collectors.joining("; "));

        return ResponseEntity.badRequest().body(
                ApiError.of(
                        "VALIDATION_FAILED",
                        description,
                        request
                )
        );
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ApiError> handleInvalidRequest(
            Exception exception,
            HttpServletRequest request
    ) {
        return ResponseEntity.badRequest().body(
                ApiError.of(
                        "INVALID_REQUEST",
                        "Request body or parameter format is invalid",
                        request
                )
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(
            Exception exception,
            HttpServletRequest request
    ) {
        ApiError error = ApiError.of(
                "INTERNAL_ERROR",
                "An unexpected error occurred",
                request
        );

        log.error(
                "Catalog operation failed. Correlation ID: {}",
                error.correlationId(),
                exception
        );

        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(error);
    }
}
