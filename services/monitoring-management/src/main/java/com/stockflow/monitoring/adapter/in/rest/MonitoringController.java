package com.stockflow.monitoring.adapter.in.rest;

import com.stockflow.monitoring.application.port.in.MonitoringUseCase;
import com.stockflow.monitoring.configuration.JwtIdentity;
import com.stockflow.monitoring.domain.model.ProductRule;
import com.stockflow.monitoring.domain.model.Threshold;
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
@RequestMapping("/api/v1/monitoring")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "400", description = "Invalid input or pagination",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "401", description = "Missing or invalid bearer token",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "Insufficient scope",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class MonitoringController {
    private final MonitoringUseCase service;

    public MonitoringController(MonitoringUseCase service) {
        this.service = service;
    }

    @GetMapping("/settings")
    @Operation(summary = "Get the default low-stock threshold (monitoring.read)")
    @ApiResponse(responseCode = "200", description = "Tenant default", useReturnTypeSchema = true)
    public Settings settings(@AuthenticationPrincipal Jwt jwt) {
        return new Settings(service.settings(JwtIdentity.tenantId(jwt)).value());
    }

    @PutMapping("/settings")
    @Operation(summary = "Set the default low-stock threshold and reevaluate products without a rule (monitoring.write)")
    @ApiResponse(responseCode = "200", description = "Updated tenant default", useReturnTypeSchema = true)
    public Settings configure(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Settings input) {
        return new Settings(service.configure(JwtIdentity.tenantId(jwt), input.toThreshold()).value());
    }

    @GetMapping("/rules")
    @Operation(summary = "List product rules ordered by product ID (monitoring.read)")
    @ApiResponse(responseCode = "200", description = "Product rules", useReturnTypeSchema = true)
    public List<RuleResponse> rules(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return service.rules(JwtIdentity.tenantId(jwt), limit, offset).stream().map(RuleResponse::from).toList();
    }

    @PutMapping("/rules/{productId}")
    @Operation(summary = "Create or replace a product rule and reevaluate the product (monitoring.write)",
            description = "The product is not checked against Product Catalog.")
    @ApiResponse(responseCode = "200", description = "Saved rule", useReturnTypeSchema = true)
    public RuleResponse saveRule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID productId,
                                 @Valid @RequestBody Settings input) {
        return RuleResponse.from(service.saveRule(JwtIdentity.tenantId(jwt), productId, input.toThreshold()));
    }

    @DeleteMapping("/rules/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a product rule idempotently and reevaluate the product (monitoring.write)")
    @ApiResponse(responseCode = "204", description = "The product has no rule")
    public void deleteRule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID productId) {
        service.deleteRule(JwtIdentity.tenantId(jwt), productId);
    }

    @GetMapping("/products")
    @Operation(summary = "List known products ordered by product ID (monitoring.read)")
    @ApiResponse(responseCode = "200", description = "Products with their effective threshold", useReturnTypeSchema = true)
    public List<ProductResponse> products(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Boolean lowStock,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return service.products(JwtIdentity.tenantId(jwt), lowStock, limit, offset)
                .stream().map(ProductResponse::from).toList();
    }

    public record Settings(
            @NotNull @Min(0) @Max(Threshold.MAX) @Schema(example = "10") Integer lowStockThreshold) {
        Threshold toThreshold() {
            return new Threshold(lowStockThreshold);
        }
    }

    public record RuleResponse(UUID productId, int lowStockThreshold, Instant updatedAt) {
        static RuleResponse from(ProductRule rule) {
            return new RuleResponse(rule.productId(), rule.threshold().value(), rule.updatedAt());
        }
    }

    public record ProductResponse(UUID productId, long quantity, int lowStockThreshold,
                                  boolean lowStock, Instant updatedAt) {
        static ProductResponse from(MonitoringUseCase.ProductView view) {
            return new ProductResponse(view.productId(), view.quantity(), view.threshold().value(),
                    view.lowStock(), view.updatedAt());
        }
    }
}
