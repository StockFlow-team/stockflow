package com.stockflow.identity.adapter.in.rest;

import com.stockflow.identity.application.port.in.IdentityUseCase;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

@RestControllerAdvice(assignableTypes = IdentityController.class)
public class IdentityAdvice extends RequestBodyAdviceAdapter {
    private static final int MAX_BYTES = 8192;

    @Override
    public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter,
            Type type, Class<? extends HttpMessageConverter<?>> converter) throws IOException {
        // Bound the actual stream, including requests without a Content-Length.
        byte[] bytes = message.getBody().readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new TooLarge();
        return new HttpInputMessage() {
            public InputStream getBody() {
                return new ByteArrayInputStream(bytes);
            }

            public HttpHeaders getHeaders() {
                return message.getHeaders();
            }
        };
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> failure(Exception failure) {
        return switch (failure) {
            case IdentityUseCase.DuplicateIdentity ignored -> error(409, "Registration unavailable");
            case IdentityUseCase.Unauthenticated ignored -> error(401, "Authentication failed");
            case RequestLimits.TooManyRequests ignored -> ResponseEntity.status(429)
                    .header("Retry-After", "60").body(new ErrorBody("Too many requests"));
            case TooLarge ignored -> error(413, "Request too large");
            case HttpMediaTypeNotSupportedException ignored -> error(415, "JSON required");
            case HttpMessageNotReadableException ignored -> error(400, "Invalid request");
            case MethodArgumentNotValidException ignored -> error(400, "Invalid request");
            case IllegalArgumentException ignored -> error(400, "Invalid request");
            default -> error(500, "Unable to complete request");
        };
    }

    private ResponseEntity<ErrorBody> error(int status, String description) {
        return ResponseEntity.status(status).body(new ErrorBody(description));
    }

    private record ErrorBody(String description) {}
    private static final class TooLarge extends RuntimeException {}
}
