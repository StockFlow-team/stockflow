package com.stockflow.alert.adapter.in.rest;

import com.stockflow.alert.application.port.in.AlertUseCase;
import com.stockflow.alert.application.port.in.AlertUseCase.Summary;
import com.stockflow.alert.configuration.JwtIdentity;
import com.stockflow.alert.domain.model.Alert;
import com.stockflow.alert.domain.model.AlertCondition;
import com.stockflow.alert.domain.model.AlertStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/alerts")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "400", description = "Invalid filter, pagination or alert ID",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "401", description = "Missing or invalid bearer token",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "Insufficient scope",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class AlertController {
    private final AlertUseCase service;

    public AlertController(AlertUseCase service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "List alerts, newest first (alerts.read)")
    @ApiResponse(responseCode = "200", description = "Alerts", useReturnTypeSchema = true)
    public List<AlertResponse> alerts(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) AlertStatus status,
            @RequestParam(required = false) UUID productId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return service.alerts(JwtIdentity.tenantId(jwt), status, productId, limit, offset)
                .stream().map(AlertResponse::from).toList();
    }

    @GetMapping("/summary")
    @Operation(summary = "Count alerts by status (alerts.read)")
    @ApiResponse(responseCode = "200", description = "Number of alerts in each status", useReturnTypeSchema = true)
    public Summary summary(@AuthenticationPrincipal Jwt jwt) {
        return service.summary(JwtIdentity.tenantId(jwt));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get an alert (alerts.read)")
    @ApiResponse(responseCode = "200", description = "Alert", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "The tenant has no such alert",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public AlertResponse alert(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AlertResponse.from(service.alert(JwtIdentity.tenantId(jwt), id));
    }

    @PostMapping("/{id}/acknowledge")
    @Operation(summary = "Acknowledge an open alert idempotently (alerts.write)")
    @ApiResponse(responseCode = "200", description = "Acknowledged alert", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "The tenant has no such alert",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The alert is already resolved",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public AlertResponse acknowledge(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AlertResponse.from(service.acknowledge(JwtIdentity.tenantId(jwt), id, jwt.getSubject()));
    }

    public record AlertResponse(UUID id, UUID productId, AlertCondition condition, AlertStatus status, long quantity,
                                int threshold, Instant openedAt, Instant acknowledgedAt, String acknowledgedBy,
                                Instant resolvedAt, Instant updatedAt) {
        static AlertResponse from(Alert alert) {
            return new AlertResponse(alert.id(), alert.productId(), alert.condition(), alert.status(),
                    alert.quantity(), alert.threshold(), alert.openedAt(), alert.acknowledgedAt(),
                    alert.acknowledgedBy(), alert.resolvedAt(), alert.updatedAt());
        }
    }
}
