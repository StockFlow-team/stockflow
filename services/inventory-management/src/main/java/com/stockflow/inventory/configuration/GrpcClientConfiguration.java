package com.stockflow.inventory.configuration;

import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("local")
public class GrpcClientConfiguration {

    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel catalogChannel(
            @Value("${stockflow.catalog.grpc.host}") String host,
            @Value("${stockflow.catalog.grpc.port}") int port
    ) {

        return ManagedChannelBuilder
                .forAddress(host, port)
                .usePlaintext()
                .disableRetry()
                .build();
    }

    @Bean
    public ProductCatalogServiceGrpc.ProductCatalogServiceBlockingStub
            catalogStub(ManagedChannel catalogChannel) {

        return ProductCatalogServiceGrpc
                .newBlockingStub(catalogChannel);
    }
}
