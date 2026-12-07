package com.stockflow.inventory.configuration;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogResilienceConfigurationTest {

    private CircuitBreaker circuitBreaker;

    @BeforeEach
    void setUp() {

        circuitBreaker =
                new CatalogResilienceConfiguration()
                        .catalogCircuitBreaker(
                                10,
                                5,
                                50,
                                10,
                                2
                        );
    }

    @Test
    void shouldRemainClosedWhenCallsSucceed() {

        for (int i = 0; i < 5; i++) {

            boolean result =
                    circuitBreaker.executeSupplier(
                            () -> true
                    );

            assertTrue(result);
        }

        assertEquals(
                CircuitBreaker.State.CLOSED,
                circuitBreaker.getState()
        );

        assertEquals(
                5,
                circuitBreaker.getMetrics()
                        .getNumberOfSuccessfulCalls()
        );
    }

    @Test
    void shouldIgnoreExpectedBusinessAndAuthorizationErrors() {

        Status[] ignoredStatuses = {

                Status.NOT_FOUND,

                Status.INVALID_ARGUMENT,

                Status.UNAUTHENTICATED,

                Status.PERMISSION_DENIED,

                Status.CANCELLED
        };

        for (int i = 0; i < 3; i++) {

            for (Status status : ignoredStatuses) {

                assertThrows(
                        StatusRuntimeException.class,

                        () -> circuitBreaker.executeSupplier(
                                () -> {
                                    throw status.asRuntimeException();
                                }
                        )
                );
            }
        }

        assertEquals(
                CircuitBreaker.State.CLOSED,
                circuitBreaker.getState()
        );

        assertEquals(
                0,
                circuitBreaker.getMetrics()
                        .getNumberOfFailedCalls()
        );

        assertEquals(
                0,
                circuitBreaker.getMetrics()
                        .getNumberOfBufferedCalls()
        );
    }

    @Test
    void shouldOpenAfterRepeatedUnavailableResponses() {

        openCircuit();

        assertEquals(
                CircuitBreaker.State.OPEN,
                circuitBreaker.getState()
        );
    }

    @Test
    void shouldCountDeadlineFailures() {

        for (int i = 0; i < 5; i++) {

            assertThrows(
                    StatusRuntimeException.class,

                    () -> circuitBreaker.executeSupplier(
                            () -> {
                                throw Status.DEADLINE_EXCEEDED
                                        .asRuntimeException();
                            }
                    )
            );
        }

        assertEquals(
                CircuitBreaker.State.OPEN,
                circuitBreaker.getState()
        );

        assertEquals(
                5,
                circuitBreaker.getMetrics()
                        .getNumberOfFailedCalls()
        );
    }

    @Test
    void shouldRejectCallsWithoutInvokingTheDependency() {

        openCircuit();

        AtomicInteger downstreamInvocations =
                new AtomicInteger();

        assertThrows(
                CallNotPermittedException.class,

                () -> circuitBreaker.executeSupplier(
                        () -> {
                            downstreamInvocations.incrementAndGet();
                            return true;
                        }
                )
        );

        assertEquals(
                0,
                downstreamInvocations.get()
        );
    }

    @Test
    void shouldCloseAfterSuccessfulRecoveryCalls() {

        openCircuit();

        circuitBreaker.transitionToHalfOpenState();

        assertEquals(
                CircuitBreaker.State.HALF_OPEN,
                circuitBreaker.getState()
        );

        assertTrue(
                circuitBreaker.executeSupplier(
                        () -> true
                )
        );

        assertEquals(
                CircuitBreaker.State.HALF_OPEN,
                circuitBreaker.getState()
        );

        assertTrue(
                circuitBreaker.executeSupplier(
                        () -> true
                )
        );

        assertEquals(
                CircuitBreaker.State.CLOSED,
                circuitBreaker.getState()
        );
    }

    @Test
    void shouldReopenWhenRecoveryFails() {

        openCircuit();

        circuitBreaker.transitionToHalfOpenState();

        for (int i = 0; i < 2; i++) {

            assertThrows(
                    StatusRuntimeException.class,

                    () -> circuitBreaker.executeSupplier(
                            () -> {
                                throw Status.UNAVAILABLE
                                        .asRuntimeException();
                            }
                    )
            );
        }

        assertEquals(
                CircuitBreaker.State.OPEN,
                circuitBreaker.getState()
        );
    }

    private void openCircuit() {

        for (int i = 0; i < 5; i++) {

            assertThrows(
                    StatusRuntimeException.class,

                    () -> circuitBreaker.executeSupplier(
                            () -> {
                                throw Status.UNAVAILABLE
                                        .asRuntimeException();
                            }
                    )
            );
        }
    }
}
