package com.stockflow.replenishment.adapter.in.rest;

import jakarta.servlet.http.HttpServletRequest;

import java.time.Instant;
import java.util.UUID;

public record ApiError(
        String code,
        String description,
        Instant timestamp,
        String correlationId
) {

    public static ApiError of(
            String code,
            String description,
            HttpServletRequest request
    ) {
        Object value = request.getAttribute(
                CorrelationIdFilter.ATTRIBUTE
        );

        String correlationId = value == null
                ? UUID.randomUUID().toString()
                : value.toString();

        return new ApiError(
                code,
                description,
                Instant.now(),
                correlationId
        );
    }
}
