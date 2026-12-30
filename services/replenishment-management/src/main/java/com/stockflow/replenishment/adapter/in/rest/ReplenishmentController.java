package com.stockflow.replenishment.adapter.in.rest;

import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase;
import com.stockflow.replenishment.configuration.JwtIdentity;
import com.stockflow.replenishment.domain.model.ProductTarget;
import com.stockflow.replenishment.domain.model.Suggestion;
import com.stockflow.replenishment.domain.model.SuggestionStatus;
import com.stockflow.replenishment.domain.model.TargetStock;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/replenishment")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "400", description = "Invalid input, filter, pagination or ID",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "401", description = "Missing or invalid bearer token",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "Insufficient scope",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class ReplenishmentController {
    private final ReplenishmentUseCase service;

    public ReplenishmentController(ReplenishmentUseCase service) {
        this.service = service;
    }

    @GetMapping("/settings")
    @Operation(summary = "Get the default target stock (replenishment.read)")
    @ApiResponse(responseCode = "200", description = "Tenant default", useReturnTypeSchema = true)
    public Settings settings(@AuthenticationPrincipal Jwt jwt) {
        return new Settings(service.settings(JwtIdentity.tenantId(jwt)).value());
    }

    @PutMapping("/settings")
    @Operation(summary = "Set the default target stock and recalculate the pending suggestions that use it"
            + " (replenishment.write)")
    @ApiResponse(responseCode = "200", description = "Updated tenant default", useReturnTypeSchema = true)
    public Settings configure(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Settings input) {
        return new Settings(service.configure(JwtIdentity.tenantId(jwt), input.toTarget()).value());
    }

    @GetMapping("/targets")
    @Operation(summary = "List product targets ordered by product ID (replenishment.read)")
    @ApiResponse(responseCode = "200", description = "Product targets", useReturnTypeSchema = true)
    public List<TargetResponse> targets(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return service.targets(JwtIdentity.tenantId(jwt), limit, offset).stream().map(TargetResponse::from).toList();
    }

    @PutMapping("/targets/{productId}")
    @Operation(summary = "Create or replace a product target and recalculate its pending suggestion"
            + " (replenishment.write)", description = "The product is not checked against Product Catalog.")
    @ApiResponse(responseCode = "200", description = "Saved target", useReturnTypeSchema = true)
    public TargetResponse saveTarget(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID productId,
                                     @Valid @RequestBody Settings input) {
        return TargetResponse.from(service.saveTarget(JwtIdentity.tenantId(jwt), productId, input.toTarget()));
    }

    @DeleteMapping("/targets/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a product target idempotently and recalculate its pending suggestion"
            + " (replenishment.write)")
    @ApiResponse(responseCode = "204", description = "The product has no target of its own")
    public void deleteTarget(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID productId) {
        service.deleteTarget(JwtIdentity.tenantId(jwt), productId);
    }

    @GetMapping("/suggestions")
    @Operation(summary = "List suggestions, newest first (replenishment.read)")
    @ApiResponse(responseCode = "200", description = "Suggestions", useReturnTypeSchema = true)
    public List<SuggestionResponse> suggestions(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) SuggestionStatus status,
            @RequestParam(required = false) UUID productId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return service.suggestions(JwtIdentity.tenantId(jwt), status, productId, limit, offset)
                .stream().map(SuggestionResponse::from).toList();
    }

    @GetMapping("/suggestions/{id}")
    @Operation(summary = "Get a suggestion (replenishment.read)")
    @ApiResponse(responseCode = "200", description = "Suggestion", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "The tenant has no such suggestion",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public SuggestionResponse suggestion(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return SuggestionResponse.from(service.suggestion(JwtIdentity.tenantId(jwt), id));
    }

    @PostMapping("/suggestions/{id}/accept")
    @Operation(summary = "Accept a pending suggestion idempotently (replenishment.write)",
            description = "Records the decision and freezes the values. It does not change stock.")
    @ApiResponse(responseCode = "200", description = "Accepted suggestion", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "The tenant has no such suggestion",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The suggestion is already dismissed or closed",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public SuggestionResponse accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return SuggestionResponse.from(service.accept(JwtIdentity.tenantId(jwt), id, jwt.getSubject()));
    }

    @PostMapping("/suggestions/{id}/dismiss")
    @Operation(summary = "Dismiss a pending suggestion idempotently (replenishment.write)")
    @ApiResponse(responseCode = "200", description = "Dismissed suggestion", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "The tenant has no such suggestion",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The suggestion is already accepted or closed",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public SuggestionResponse dismiss(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return SuggestionResponse.from(service.dismiss(JwtIdentity.tenantId(jwt), id, jwt.getSubject()));
    }

    public record Settings(
            @NotNull @Min(1) @Max(TargetStock.MAX) @Schema(example = "20") Integer targetStock) {
        TargetStock toTarget() {
            return new TargetStock(targetStock);
        }
    }

    public record TargetResponse(UUID productId, int targetStock, Instant updatedAt) {
        static TargetResponse from(ProductTarget target) {
            return new TargetResponse(target.productId(), target.target().value(), target.updatedAt());
        }
    }

    public record SuggestionResponse(UUID id, UUID productId, String productName, String productSku,
                                     SuggestionStatus status, long quantity, int threshold,
                                     @Schema(description = "Effective target, always above the threshold")
                                     int targetStock,
                                     int suggestedUnits, Instant createdAt, Instant updatedAt, Instant decidedAt,
                                     String decidedBy, Instant closedAt) {
        static SuggestionResponse from(Suggestion suggestion) {
            return new SuggestionResponse(suggestion.id(), suggestion.productId(), suggestion.productName(),
                    suggestion.productSku(), suggestion.status(), suggestion.quantity(), suggestion.threshold(),
                    suggestion.targetStock(), suggestion.suggestedUnits(), suggestion.createdAt(),
                    suggestion.updatedAt(), suggestion.decidedAt(), suggestion.decidedBy(), suggestion.closedAt());
        }
    }
}
