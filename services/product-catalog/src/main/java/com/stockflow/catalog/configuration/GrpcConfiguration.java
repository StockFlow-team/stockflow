
package com.stockflow.catalog.configuration;

import com.stockflow.catalog.adapter.in.grpc.GrpcAuthenticationInterceptor;
import com.stockflow.catalog.adapter.in.grpc.GrpcProductAdapter;

import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContextBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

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
            Environment environment,
            SslBundles bundles,
            @Value("${stockflow.grpc.host}") String host,
            @Value("${stockflow.grpc.port}") int port
    ) throws IOException {

        NettyServerBuilder builder = NettyServerBuilder
                .forAddress(new InetSocketAddress(host, port))
                .addService(
                        ServerInterceptors.intercept(
                                adapter,
                                interceptor
                        )
                );

        if (environment.matchesProfiles("qa")) {
            var keys = bundles.getBundle("catalog").getManagers().getKeyManagerFactory();
            builder.sslContext(GrpcSslContexts
                    .configure(SslContextBuilder.forServer(keys), SslProvider.JDK)
                    .protocols("TLSv1.3", "TLSv1.2")
                    .build());
        }

        Server server = builder.build().start();

        log.info(
                "Product Catalog gRPC server started on {}:{}",
                host,
                server.getPort()
        );

        return server;
    }
}
