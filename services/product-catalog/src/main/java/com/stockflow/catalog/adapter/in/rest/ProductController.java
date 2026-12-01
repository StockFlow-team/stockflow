
package com.stockflow.catalog.adapter.in.rest;

import com.stockflow.catalog.application.port.in.ProductUseCase;
import com.stockflow.catalog.configuration.JwtIdentity;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "Product Catalog")
@SecurityRequirement(name = "bearerAuth")
public class ProductController {

    private final ProductUseCase useCase;

    public ProductController(ProductUseCase useCase) {
        this.useCase = useCase;
    }

    @PostMapping
    public ResponseEntity<ProductResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ProductRequest request
    ) {
        ProductResponse response = ProductResponse.from(
                useCase.create(
                        JwtIdentity.tenantId(jwt),
                        request.toCommand()
                )
        );

        URI location = URI.create(
                "/api/v1/products/" + response.id()
        );

        return ResponseEntity
                .created(location)
                .body(response);
    }

    @GetMapping
    public List<ProductResponse> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "limit", defaultValue = "50")
            int limit,
            @RequestParam(name = "offset", defaultValue = "0")
            int offset
    ) {
        return useCase.list(
                        JwtIdentity.tenantId(jwt),
                        limit,
                        offset
                )
                .stream()
                .map(ProductResponse::from)
                .toList();
    }

    @GetMapping("/{id}")
    public ProductResponse find(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") UUID id
    ) {
        return ProductResponse.from(
                useCase.find(
                        JwtIdentity.tenantId(jwt),
                        id
                )
        );
    }

    @PutMapping("/{id}")
    public ProductResponse update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") UUID id,
            @Valid @RequestBody ProductRequest request
    ) {
        return ProductResponse.from(
                useCase.update(
                        JwtIdentity.tenantId(jwt),
                        id,
                        request.toCommand()
                )
        );
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deactivate(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") UUID id
    ) {
        useCase.deactivate(
                JwtIdentity.tenantId(jwt),
                id
        );

        return ResponseEntity.noContent().build();
    }
}
