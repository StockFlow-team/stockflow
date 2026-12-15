package com.stockflow.expiration.configuration;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import io.grpc.StatusRuntimeException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class CatalogResilienceConfiguration {

    private static final Logger log =
            LoggerFactory.getLogger(
                    CatalogResilienceConfiguration.class
            );

    @Bean
    public CircuitBreaker catalogCircuitBreaker(

            @Value("${stockflow.catalog.resilience.window-size:${CATALOG_CB_WINDOW_SIZE:10}}")
            int windowSize,

            @Value("${stockflow.catalog.resilience.minimum-calls:${CATALOG_CB_MINIMUM_CALLS:5}}")
            int minimumCalls,

            @Value("${stockflow.catalog.resilience.failure-rate:${CATALOG_CB_FAILURE_RATE:50}}")
            float failureRate,

            @Value("${stockflow.catalog.resilience.open-wait-seconds:${CATALOG_CB_OPEN_WAIT_SECONDS:10}}")
            long openWaitSeconds,

            @Value("${stockflow.catalog.resilience.half-open-calls:${CATALOG_CB_HALF_OPEN_CALLS:2}}")
            int halfOpenCalls
    ) {

        if (minimumCalls > windowSize) {
            throw new IllegalArgumentException(
                    "Minimum calls cannot exceed sliding window size"
            );
        }

        CircuitBreakerConfig configuration =
                CircuitBreakerConfig.custom()

                        .slidingWindowType(
                                CircuitBreakerConfig
                                        .SlidingWindowType.COUNT_BASED
                        )

                        .slidingWindowSize(windowSize)

                        .minimumNumberOfCalls(minimumCalls)

                        .failureRateThreshold(failureRate)

                        .waitDurationInOpenState(
                                Duration.ofSeconds(openWaitSeconds)
                        )

                        .permittedNumberOfCallsInHalfOpenState(
                                halfOpenCalls
                        )

                        .automaticTransitionFromOpenToHalfOpenEnabled(
                                false
                        )

                        .ignoreException(
                                CatalogResilienceConfiguration
                                        ::isIgnoredFailure
                        )

                        .build();

        CircuitBreaker circuitBreaker =
                CircuitBreaker.of(
                        "productCatalog",
                        configuration
                );

        circuitBreaker.getEventPublisher()
                .onStateTransition(event ->
                        log.info(
                                "Product Catalog circuit breaker: {}",
                                event.getStateTransition()
                        )
                );

        return circuitBreaker;
    }

    private static boolean isIgnoredFailure(
            Throwable throwable
    ) {

        if (!(throwable instanceof StatusRuntimeException exception)) {
            return false;
        }

        return switch (exception.getStatus().getCode()) {

            case NOT_FOUND,
                 INVALID_ARGUMENT,
                 UNAUTHENTICATED,
                 PERMISSION_DENIED,
                 CANCELLED -> true;

            default -> false;
        };
    }
}
