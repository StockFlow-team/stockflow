
package com.stockflow.inventory.adapter.out.grpc;

import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;
import com.stockflow.contracts.catalog.v1.ValidateProductRequest;

import com.stockflow.inventory.application.port.out.ProductGateway;
import com.stockflow.inventory.configuration.JwtIdentity;
import com.stockflow.inventory.domain.exception.InventoryException;

import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class GrpcProductGateway implements ProductGateway {

    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of(
                    "authorization",
                    Metadata.ASCII_STRING_MARSHALLER
            );

    private final ProductCatalogServiceGrpc
            .ProductCatalogServiceBlockingStub catalogStub;

    private final long timeoutMs;

    public GrpcProductGateway(
            ProductCatalogServiceGrpc
                    .ProductCatalogServiceBlockingStub catalogStub,

            @Value("${stockflow.catalog.grpc.timeout-ms}")
            long timeoutMs
    ) {
        this.catalogStub = catalogStub;
        this.timeoutMs = timeoutMs;
    }

    @Override
    public boolean isActive(
            UUID tenantId,
            UUID productId
    ) {

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {

            throw new InventoryException(
                    InventoryException.Code.UNAUTHENTICATED,
                    "Authenticated JWT is required"
            );
        }

        var jwt = jwtAuth.getToken();

        if (!tenantId.equals(JwtIdentity.tenantId(jwt))) {

            throw new InventoryException(
                    InventoryException.Code.CATALOG_ACCESS_DENIED,
                    "Tenant context does not match authentication"
            );
        }

        if (!JwtIdentity.hasScope(jwt, "catalog.read")) {

            throw new InventoryException(
                    InventoryException.Code.CATALOG_ACCESS_DENIED,
                    "catalog.read permission is required"
            );
        }

        Metadata metadata = new Metadata();

        metadata.put(
                AUTHORIZATION,
                "Bearer " + jwt.getTokenValue()
        );

        var request = ValidateProductRequest
                .newBuilder()
                .setProductId(productId.toString())
                .build();

        try {

            var response = catalogStub
                    .withInterceptors(
                            MetadataUtils.newAttachHeadersInterceptor(
                                    metadata
                            )
                    )
                    .withDeadlineAfter(
                            timeoutMs,
                            TimeUnit.MILLISECONDS
                    )
                    .validateProduct(request);

            if (!productId.toString().equals(
                    response.getProductId()
            )) {

                throw new InventoryException(
                        InventoryException.Code.CATALOG_UNAVAILABLE,
                        "Invalid response from Product Catalog"
                );
            }

            return response.getActive();

        } catch (StatusRuntimeException exception) {

            throw switch (exception.getStatus().getCode()) {

                case NOT_FOUND -> new InventoryException(
                        InventoryException.Code.PRODUCT_NOT_FOUND,
                        "Product was not found for the tenant"
                );

                case UNAUTHENTICATED -> new InventoryException(
                        InventoryException.Code.UNAUTHENTICATED,
                        "Product Catalog rejected authentication"
                );

                case PERMISSION_DENIED -> new InventoryException(
                        InventoryException.Code.CATALOG_ACCESS_DENIED,
                        "Product validation is not authorized"
                );

                case INVALID_ARGUMENT -> new IllegalArgumentException(
                        "Invalid product reference"
                );

                default -> new InventoryException(
                        InventoryException.Code.CATALOG_UNAVAILABLE,
                        "Product Catalog is temporarily unavailable"
                );
            };
        }
    }
}
