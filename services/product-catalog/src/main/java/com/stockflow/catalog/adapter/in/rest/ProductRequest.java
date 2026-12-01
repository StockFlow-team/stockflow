
package com.stockflow.catalog.adapter.in.rest;

import com.stockflow.catalog.application.port.in.ProductUseCase;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProductRequest(

        @NotBlank
        @Size(max = 64)
        String sku,

        @NotBlank
        @Size(max = 150)
        String name,

        @Size(max = 1000)
        String description,

        @NotBlank
        @Size(max = 100)
        String category

) {

    public ProductUseCase.ProductData toCommand() {
        return new ProductUseCase.ProductData(
                sku,
                name,
                description,
                category
        );
    }
}
