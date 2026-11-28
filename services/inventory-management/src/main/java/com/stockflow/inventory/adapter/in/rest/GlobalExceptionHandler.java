
package com.stockflow.inventory.adapter.in.rest;

import com.stockflow.inventory.domain.exception.InventoryException;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.stream.Collectors;

@RestControllerAdvice(assignableTypes = InventoryController.class)
public class GlobalExceptionHandler {

    private static final Logger log =
            LoggerFactory.getLogger(
                    GlobalExceptionHandler.class
            );

    @ExceptionHandler(InventoryException.class)
    public ResponseEntity<ApiError> handleInventoryException(
            InventoryException exception,
            HttpServletRequest request
    ) {

        HttpStatus status = switch (exception.getCode()) {

            case PRODUCT_NOT_FOUND,
                 INVENTORY_NOT_FOUND -> HttpStatus.NOT_FOUND;

            case INACTIVE_PRODUCT,
                 INSUFFICIENT_STOCK,
                 STOCK_LIMIT_EXCEEDED,
                 IDEMPOTENCY_CONFLICT -> HttpStatus.CONFLICT;

            case CATALOG_UNAVAILABLE ->
                    HttpStatus.SERVICE_UNAVAILABLE;

            case CATALOG_ACCESS_DENIED ->
                    HttpStatus.FORBIDDEN;

            case UNAUTHENTICATED ->
                    HttpStatus.UNAUTHORIZED;
        };

        return error(
                status,
                exception.getCode().name(),
                exception.getMessage(),
                request
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleInvalidArgument(
            IllegalArgumentException exception,
            HttpServletRequest request
    ) {

        return error(
                HttpStatus.BAD_REQUEST,
                "INVALID_ARGUMENT",
                exception.getMessage(),
                request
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
                .map(field ->
                        field.getField()
                                + ": "
                                + field.getDefaultMessage()
                )
                .distinct()
                .collect(Collectors.joining("; "));

        return error(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_FAILED",
                description,
                request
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

        return error(
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST",
                "Request body or parameter format is invalid",
                request
        );
    }

    @ExceptionHandler(TransientDataAccessException.class)
    public ResponseEntity<ApiError> handleTemporaryDatabaseFailure(
            TransientDataAccessException exception,
            HttpServletRequest request
    ) {

        return error(
                HttpStatus.SERVICE_UNAVAILABLE,
                "DATABASE_TEMPORARILY_UNAVAILABLE",
                "Retry the operation using the same movement ID",
                request
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(
            Exception exception,
            HttpServletRequest request
    ) {

        ApiError apiError = ApiError.of(
                "INTERNAL_ERROR",
                "An unexpected error occurred",
                request
        );

        log.error(
                "Inventory operation failed. Correlation ID: {}",
                apiError.correlationId(),
                exception
        );

        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(apiError);
    }

    private ResponseEntity<ApiError> error(
            HttpStatus status,
            String code,
            String description,
            HttpServletRequest request
    ) {

        var response = ResponseEntity.status(status);

        if (status == HttpStatus.UNAUTHORIZED) {
            response.header("WWW-Authenticate", "Bearer");
        }

        return response.body(
                ApiError.of(
                        code,
                        description,
                        request
                )
        );
    }
}
