package com.stockflow.notification.adapter.in.rest;

import com.stockflow.notification.application.port.in.NotificationUseCase;
import com.stockflow.notification.configuration.JwtIdentity;
import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.DeliveryStatus;
import com.stockflow.notification.domain.model.NotificationSettings;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "400", description = "Invalid input, filter, pagination or notification ID",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "401", description = "Missing or invalid bearer token",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "Insufficient scope",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class NotificationController {
    private final NotificationUseCase service;

    public NotificationController(NotificationUseCase service) {
        this.service = service;
    }

    @GetMapping("/settings")
    @Operation(summary = "Get who receives the notifications (notifications.read)")
    @ApiResponse(responseCode = "200", description = "Tenant settings", useReturnTypeSchema = true)
    public SettingsResponse settings(@AuthenticationPrincipal Jwt jwt) {
        return SettingsResponse.from(service.settings(JwtIdentity.tenantId(jwt)));
    }

    @PutMapping("/settings")
    @Operation(summary = "Replace the recipient and enable or disable notifications (notifications.write)")
    @ApiResponse(responseCode = "200", description = "Updated tenant settings", useReturnTypeSchema = true)
    public SettingsResponse configure(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SettingsRequest input) {
        return SettingsResponse.from(
                service.configure(JwtIdentity.tenantId(jwt), input.recipientEmail(), input.enabled()));
    }

    @GetMapping
    @Operation(summary = "List notifications, newest first (notifications.read)")
    @ApiResponse(responseCode = "200", description = "Notifications", useReturnTypeSchema = true)
    public List<DeliveryResponse> deliveries(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) DeliveryStatus status,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return service.deliveries(JwtIdentity.tenantId(jwt), status, limit, offset)
                .stream().map(DeliveryResponse::from).toList();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a notification (notifications.read)")
    @ApiResponse(responseCode = "200", description = "Notification", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "The tenant has no such notification",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public DeliveryResponse delivery(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return DeliveryResponse.from(service.delivery(JwtIdentity.tenantId(jwt), id));
    }

    public record SettingsRequest(
            @Schema(description = "One address of at most 254 characters. Required when enabled is true.",
                    example = "warehouse@example.com", nullable = true) String recipientEmail,
            @NotNull Boolean enabled) {
        public SettingsRequest {
            if (recipientEmail != null) recipientEmail = recipientEmail.strip();
        }
    }

    public record SettingsResponse(String recipientEmail, boolean enabled, Instant updatedAt) {
        static SettingsResponse from(NotificationSettings settings) {
            return new SettingsResponse(settings.recipientEmail(), settings.enabled(), settings.updatedAt());
        }
    }

    public record DeliveryResponse(UUID id, UUID alertId, UUID productId, String productName, String productSku,
                                   long quantity, int threshold, String recipientEmail, DeliveryStatus status,
                                   int attempts, String lastError, Instant createdAt, Instant updatedAt,
                                   Instant sentAt) {
        static DeliveryResponse from(Delivery delivery) {
            return new DeliveryResponse(delivery.id(), delivery.alertId(), delivery.productId(),
                    delivery.productName(), delivery.productSku(), delivery.quantity(), delivery.threshold(),
                    delivery.recipientEmail(), delivery.status(), delivery.attempts(), delivery.lastError(),
                    delivery.createdAt(), delivery.updatedAt(), delivery.sentAt());
        }
    }
}
