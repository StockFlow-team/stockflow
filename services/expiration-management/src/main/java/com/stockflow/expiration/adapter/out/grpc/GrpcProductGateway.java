package com.stockflow.expiration.adapter.out.grpc;

import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;
import com.stockflow.contracts.catalog.v1.ValidateProductRequest;

import com.stockflow.expiration.application.port.out.ProductGateway;
import com.stockflow.expiration.configuration.JwtIdentity;
import com.stockflow.expiration.domain.exception.ExpirationException;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;

import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Objects;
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

    private final CircuitBreaker circuitBreaker;

    private final long timeoutMs;

    public GrpcProductGateway(
            ProductCatalogServiceGrpc
                    .ProductCatalogServiceBlockingStub catalogStub,

            @Value("${stockflow.catalog.grpc.timeout-ms}")
            long timeoutMs,

            @Qualifier("catalogCircuitBreaker")
            CircuitBreaker circuitBreaker
    ) {

        if (timeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "Catalog gRPC timeout must be positive"
            );
        }

        this.catalogStub =
                Objects.requireNonNull(catalogStub);

        this.circuitBreaker =
                Objects.requireNonNull(circuitBreaker);

        this.timeoutMs = timeoutMs;
    }

    @Override
    public boolean isActive(
            UUID tenantId,
            UUID productId
    ) {

        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(productId);

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {

            throw new ExpirationException(
                    ExpirationException.Code.UNAUTHENTICATED,
                    "Authenticated JWT is required"
            );
        }

        var jwt = jwtAuth.getToken();

        if (!tenantId.equals(JwtIdentity.tenantId(jwt))) {

            throw new ExpirationException(
                    ExpirationException.Code.CATALOG_ACCESS_DENIED,
                    "Tenant context does not match authentication"
            );
        }

        if (!JwtIdentity.hasScope(jwt, "catalog.read")) {

            throw new ExpirationException(
                    ExpirationException.Code.CATALOG_ACCESS_DENIED,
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

            return circuitBreaker.executeSupplier(
                    () -> validateProduct(
                            request,
                            metadata,
                            productId
                    )
            );

        } catch (CallNotPermittedException exception) {

            throw new ExpirationException(
                    ExpirationException.Code.CATALOG_UNAVAILABLE,
                    "Product Catalog is temporarily unavailable. "
                            + "Please try again later."
            );

        } catch (StatusRuntimeException exception) {

            throw mapGrpcFailure(exception);
        }
    }

    private boolean validateProduct(
            ValidateProductRequest request,
            Metadata metadata,
            UUID expectedProductId
    ) {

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

        if (!expectedProductId.toString().equals(
                response.getProductId()
        )) {

            throw new ExpirationException(
                    ExpirationException.Code.CATALOG_UNAVAILABLE,
                    "Invalid response from Product Catalog"
            );
        }

        return response.getActive();
    }

    private RuntimeException mapGrpcFailure(
            StatusRuntimeException exception
    ) {

        return switch (exception.getStatus().getCode()) {

            case NOT_FOUND -> new ExpirationException(
                    ExpirationException.Code.PRODUCT_NOT_FOUND,
                    "Product was not found for the tenant"
            );

            case UNAUTHENTICATED -> new ExpirationException(
                    ExpirationException.Code.UNAUTHENTICATED,
                    "Product Catalog rejected authentication"
            );

            case PERMISSION_DENIED -> new ExpirationException(
                    ExpirationException.Code.CATALOG_ACCESS_DENIED,
                    "Product validation is not authorized"
            );

            case INVALID_ARGUMENT -> new IllegalArgumentException(
                    "Invalid product reference"
            );

            case DEADLINE_EXCEEDED -> new ExpirationException(
                    ExpirationException.Code.CATALOG_UNAVAILABLE,
                    "Product Catalog did not respond within "
                            + "the configured deadline"
            );

            default -> new ExpirationException(
                    ExpirationException.Code.CATALOG_UNAVAILABLE,
                    "Product Catalog is temporarily unavailable"
            );
        };
    }
}
