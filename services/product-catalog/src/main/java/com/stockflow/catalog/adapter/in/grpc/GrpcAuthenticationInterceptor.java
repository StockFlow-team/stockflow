
package com.stockflow.catalog.adapter.in.grpc;

import com.stockflow.catalog.configuration.JwtIdentity;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class GrpcAuthenticationInterceptor
        implements ServerInterceptor {

    public static final Context.Key<UUID> TENANT_ID =
            Context.key("stockflow-tenant-id");

    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of(
                    "authorization",
                    Metadata.ASCII_STRING_MARSHALLER
            );

    private final JwtDecoder jwtDecoder;

    public GrpcAuthenticationInterceptor(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next
    ) {
        String authorization = headers.get(AUTHORIZATION);

        if (authorization == null
                || !authorization.regionMatches(
                        true, 0, "Bearer ", 0, 7
                )) {
            return reject(
                    call,
                    Status.UNAUTHENTICATED
                            .withDescription("Bearer token is required")
            );
        }

        Jwt jwt;
        UUID tenantId;

        try {
            String token = authorization.substring(7).trim();

            jwt = jwtDecoder.decode(token);
            tenantId = JwtIdentity.tenantId(jwt);

        } catch (JwtException | IllegalArgumentException exception) {
            return reject(
                    call,
                    Status.UNAUTHENTICATED
                            .withDescription("Invalid bearer token")
            );
        }

        if (!JwtIdentity.hasScope(jwt, "catalog.read")) {
            return reject(
                    call,
                    Status.PERMISSION_DENIED
                            .withDescription("catalog.read is required")
            );
        }

        Context authenticatedContext = Context.current()
                .withValue(TENANT_ID, tenantId);

        return Contexts.interceptCall(
                authenticatedContext,
                call,
                headers,
                next
        );
    }

    private static <ReqT, RespT> ServerCall.Listener<ReqT> reject(
            ServerCall<ReqT, RespT> call,
            Status status
    ) {
        call.close(status, new Metadata());

        return new ServerCall.Listener<ReqT>() {
        };
    }
}
