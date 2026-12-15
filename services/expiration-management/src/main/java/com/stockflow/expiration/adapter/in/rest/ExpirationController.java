package com.stockflow.expiration.adapter.in.rest;

import com.stockflow.expiration.application.port.in.ExpirationUseCase;
import com.stockflow.expiration.configuration.JwtIdentity;
import com.stockflow.expiration.domain.model.*;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "400", description = "Invalid input or pagination",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "401", description = "Missing or invalid bearer token",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "Insufficient scope",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class ExpirationController {
    private final ExpirationUseCase service;

    public ExpirationController(ExpirationUseCase service) {
        this.service = service;
    }

    @PostMapping("/batches")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a batch for an active product (expiration.write and catalog.read)")
    @ApiResponse(responseCode = "201", description = "Batch registered", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Product not available to this tenant",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Duplicate code or inactive product",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "Catalog unavailable. No batch registered.",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public BatchResponse register(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Registration input) {
        return BatchResponse.from(service.register(JwtIdentity.tenantId(jwt), input.productId(),
                new BatchDetails(new BatchCode(input.batchCode()), input.manufacturedOn(), input.expiresOn())));
    }

    @GetMapping("/batches")
    @Operation(summary = "List batches ordered by expiration date and ID (expiration.read)")
    @ApiResponse(responseCode = "200", description = "Matching batches", useReturnTypeSchema = true)
    public List<BatchResponse> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) ExpirationStatus status,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return service.list(JwtIdentity.tenantId(jwt), productId, status, limit, offset)
                .stream().map(BatchResponse::from).toList();
    }

    @GetMapping("/batches/{id}")
    @Operation(summary = "Get a current or historical batch (expiration.read)")
    @ApiResponse(responseCode = "200", description = "Batch details", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Batch not found for tenant",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public BatchResponse find(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return BatchResponse.from(service.find(JwtIdentity.tenantId(jwt), id));
    }

    @PutMapping("/batches/{id}")
    @Operation(summary = "Replace the code and dates of an open batch (expiration.write)")
    @ApiResponse(responseCode = "200", description = "Updated batch", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Batch not found for tenant",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Duplicate code or closed batch",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public BatchResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                @Valid @RequestBody Update input) {
        return BatchResponse.from(service.update(JwtIdentity.tenantId(jwt), id,
                new BatchDetails(new BatchCode(input.batchCode()), input.manufacturedOn(), input.expiresOn())));
    }

    @PostMapping("/batches/{id}/close")
    @Operation(summary = "Close a batch idempotently (expiration.write)")
    @ApiResponse(responseCode = "200", description = "Closed batch", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Batch not found for tenant",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public BatchResponse close(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return BatchResponse.from(service.close(JwtIdentity.tenantId(jwt), id));
    }

    @GetMapping("/expiration/summary")
    @Operation(summary = "Count batches by status at the tenant threshold (expiration.read)")
    @ApiResponse(responseCode = "200", description = "Counts of batches, not stock units", useReturnTypeSchema = true)
    public ExpirationUseCase.Summary summary(@AuthenticationPrincipal Jwt jwt) {
        return service.summary(JwtIdentity.tenantId(jwt));
    }

    @GetMapping("/expiration/settings")
    @Operation(summary = "Get the warning threshold (expiration.read)")
    @ApiResponse(responseCode = "200", description = "Threshold in days", useReturnTypeSchema = true)
    public ExpirationSettings settings(@AuthenticationPrincipal Jwt jwt) {
        return service.settings(JwtIdentity.tenantId(jwt));
    }

    @PutMapping("/expiration/settings")
    @Operation(summary = "Set the warning threshold (expiration.write)")
    @ApiResponse(responseCode = "200", description = "Updated threshold", useReturnTypeSchema = true)
    public ExpirationSettings configure(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Warning input) {
        return service.configure(JwtIdentity.tenantId(jwt), new ExpirationSettings(input.warningDays()));
    }

    public record Registration(@NotNull UUID productId,
                               @NotBlank @Size(max = 64) @Schema(example = "LOT-001") String batchCode,
                               LocalDate manufacturedOn, @NotNull LocalDate expiresOn) {}

    public record Update(@NotBlank @Size(max = 64) @Schema(example = "LOT-002") String batchCode,
                         LocalDate manufacturedOn, @NotNull LocalDate expiresOn) {}

    public record Warning(@NotNull @Min(1) @Max(365) @Schema(example = "7") Integer warningDays) {}

    public record BatchResponse(UUID id, UUID tenantId, UUID productId, String batchCode,
                                LocalDate manufacturedOn, LocalDate expiresOn, ExpirationStatus status,
                                Instant closedAt, Instant createdAt, Instant updatedAt) {
        static BatchResponse from(ExpirationUseCase.BatchView view) {
            ProductBatch batch = view.batch();
            return new BatchResponse(batch.id(), batch.tenantId(), batch.productId(), batch.details().code().value(),
                    batch.details().manufacturedOn(), batch.details().expiresOn(), view.status(),
                    batch.closedAt(), batch.createdAt(), batch.updatedAt());
        }
    }
}
