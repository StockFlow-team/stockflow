
package com.stockflow.catalog.adapter.in.grpc;

import com.stockflow.catalog.application.port.in.ProductUseCase;
import com.stockflow.catalog.domain.exception.CatalogException;
import com.stockflow.catalog.domain.model.Product;

import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;
import com.stockflow.contracts.catalog.v1.ValidateProductRequest;
import com.stockflow.contracts.catalog.v1.ValidateProductResponse;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class GrpcProductAdapter
        extends ProductCatalogServiceGrpc.ProductCatalogServiceImplBase {

    private static final Logger log =
            LoggerFactory.getLogger(GrpcProductAdapter.class);

    private final ProductUseCase useCase;

    public GrpcProductAdapter(ProductUseCase useCase) {
        this.useCase = useCase;
    }

    @Override
    public void validateProduct(
            ValidateProductRequest request,
            StreamObserver<ValidateProductResponse> responseObserver
    ) {
        try {
            UUID tenantId =
                    GrpcAuthenticationInterceptor.TENANT_ID.get();

            if (tenantId == null) {
                responseObserver.onError(
                        Status.UNAUTHENTICATED.asRuntimeException()
                );
                return;
            }

            UUID productId = UUID.fromString(
                    request.getProductId()
            );

            Product product = useCase.find(
                    tenantId,
                    productId
            );

            ValidateProductResponse response =
                    ValidateProductResponse.newBuilder()
                            .setProductId(product.id().toString())
                            .setSku(product.sku())
                            .setName(product.name())
                            .setActive(product.active())
                            .build();

            responseObserver.onNext(response);
            responseObserver.onCompleted();

        } catch (IllegalArgumentException exception) {
            responseObserver.onError(
                    Status.INVALID_ARGUMENT
                            .withDescription("Invalid product ID")
                            .asRuntimeException()
            );

        } catch (CatalogException exception) {

            Status status =
                    exception.getCode()
                            == CatalogException.Code.PRODUCT_NOT_FOUND
                            ? Status.NOT_FOUND
                            : Status.FAILED_PRECONDITION;

            responseObserver.onError(
                    status.withDescription(exception.getMessage())
                            .asRuntimeException()
            );

        } catch (Exception exception) {
            log.error("Product validation failed", exception);

            responseObserver.onError(
                    Status.INTERNAL
                            .withDescription("Product validation failed")
                            .asRuntimeException()
            );
        }
    }
}
