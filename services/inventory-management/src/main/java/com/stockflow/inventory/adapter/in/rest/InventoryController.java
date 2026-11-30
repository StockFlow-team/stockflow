
package com.stockflow.inventory.adapter.in.rest;

import com.stockflow.inventory.application.port.in.InventoryUseCase;
import com.stockflow.inventory.configuration.JwtIdentity;
import com.stockflow.inventory.domain.model.MovementResult;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/inventory")
@Tag(name = "Inventory Management")
@SecurityRequirement(name = "bearerAuth")
public class InventoryController {

    private final InventoryUseCase useCase;

    public InventoryController(
            InventoryUseCase useCase
    ) {
        this.useCase = useCase;
    }

    @PostMapping("/movements")
    public ResponseEntity<MovementResponse> register(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody MovementRequest request
    ) {

        MovementResult result = useCase.register(
                JwtIdentity.tenantId(jwt),
                request.toCommand()
        );

        HttpStatus status = result.replayed()
                ? HttpStatus.OK
                : HttpStatus.CREATED;

        return ResponseEntity
                .status(status)
                .header(
                        "Idempotent-Replayed",
                        Boolean.toString(result.replayed())
                )
                .body(
                        MovementResponse.from(
                                result.movement()
                        )
                );
    }

    @GetMapping("/items")
    public List<InventoryItemResponse> list(
            @AuthenticationPrincipal Jwt jwt,

            @RequestParam(
                    name = "maxQuantity",
                    defaultValue = "1000000000000"
            )
            long maxQuantity,

            @RequestParam(
                    name = "limit",
                    defaultValue = "50"
            )
            int limit,

            @RequestParam(
                    name = "offset",
                    defaultValue = "0"
            )
            int offset
    ) {

        return useCase.list(
                        JwtIdentity.tenantId(jwt),
                        maxQuantity,
                        limit,
                        offset
                )
                .stream()
                .map(InventoryItemResponse::from)
                .toList();
    }

    @GetMapping("/items/{productId}")
    public InventoryItemResponse find(
            @AuthenticationPrincipal Jwt jwt,

            @PathVariable("productId")
            UUID productId
    ) {

        return InventoryItemResponse.from(
                useCase.find(
                        JwtIdentity.tenantId(jwt),
                        productId
                )
        );
    }

    @GetMapping("/movements")
    public List<MovementResponse> history(
            @AuthenticationPrincipal Jwt jwt,

            @RequestParam(
                    name = "productId",
                    required = false
            )
            UUID productId,

            @RequestParam(
                    name = "limit",
                    defaultValue = "50"
            )
            int limit,

            @RequestParam(
                    name = "offset",
                    defaultValue = "0"
            )
            int offset
    ) {

        return useCase.history(
                        JwtIdentity.tenantId(jwt),
                        productId,
                        limit,
                        offset
                )
                .stream()
                .map(MovementResponse::from)
                .toList();
    }
}
