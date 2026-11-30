
package com.stockflow.catalog.configuration;

import com.stockflow.catalog.adapter.in.grpc.GrpcAuthenticationInterceptor;
import com.stockflow.catalog.adapter.in.grpc.GrpcProductAdapter;

import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.net.InetSocketAddress;

@Configuration
public class GrpcConfiguration {

    private static final Logger log =
            LoggerFactory.getLogger(GrpcConfiguration.class);

    @Bean(destroyMethod = "shutdownNow")
    public Server catalogGrpcServer(
            GrpcProductAdapter adapter,
            GrpcAuthenticationInterceptor interceptor,
            @Value("${stockflow.grpc.host}") String host,
            @Value("${stockflow.grpc.port}") int port
    ) throws IOException {

        Server server = NettyServerBuilder
                .forAddress(new InetSocketAddress(host, port))
                .addService(
                        ServerInterceptors.intercept(
                                adapter,
                                interceptor
                        )
                )
                .build()
                .start();

        log.info(
                "Product Catalog gRPC server started on {}:{}",
                host,
                server.getPort()
        );

        return server;
    }
}
