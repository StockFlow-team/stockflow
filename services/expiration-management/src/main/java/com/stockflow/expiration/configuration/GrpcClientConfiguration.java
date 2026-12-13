package com.stockflow.expiration.configuration;

import com.stockflow.contracts.catalog.v1.ProductCatalogServiceGrpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContextBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslProvider;

import java.io.File;
import javax.net.ssl.SSLException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile({"local & !qa", "qa & !local"})
public class GrpcClientConfiguration {

    @Bean(destroyMethod = "shutdownNow")
    @Profile("local & !qa")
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

    @Bean(destroyMethod = "shutdownNow")
    @Profile("qa & !local")
    public ManagedChannel qaCatalogChannel(
            @Value("${stockflow.catalog.grpc.host}") String host,
            @Value("${stockflow.catalog.grpc.port}") int port,
            @Value("${stockflow.catalog.grpc.ca-file}") String caFile
    ) throws SSLException {

        return NettyChannelBuilder.forAddress(host, port)
                .sslContext(GrpcSslContexts.configure(
                        SslContextBuilder.forClient().trustManager(new File(caFile)),
                        SslProvider.JDK)
                        .protocols("TLSv1.3", "TLSv1.2")
                        .build())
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
