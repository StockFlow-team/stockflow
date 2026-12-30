package com.stockflow.inventory.integration;

import com.stockflow.inventory.adapter.out.messaging.OutboxEventPublisher;
import com.stockflow.inventory.application.port.out.InventoryRepository;
import com.stockflow.inventory.domain.model.CatalogProduct;
import com.stockflow.inventory.domain.model.MovementCommand;
import com.stockflow.inventory.domain.model.MovementType;

import org.apache.kafka.common.KafkaException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.ArgumentCaptor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// The long interval keeps the schedule out: each test runs the publisher.
@TestPropertySource(properties =
        "stockflow.events.publish-interval-ms=3600000")
@ExtendWith(OutputCaptureExtension.class)
class OutboxFailureTest extends StockEventTestSupport {

    @MockitoBean
    KafkaTemplate<String, String> kafka;

    @Autowired
    OutboxEventPublisher publisher;

    @Autowired
    InventoryRepository repository;

    @Autowired
    TransactionTemplate transaction;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();

    @BeforeEach
    void emptyOutbox() {
        jdbc.sql("DELETE FROM outbox_events").update();
    }

    @Test
    void shouldAcceptMovementsWhileTheBrokerIsUnavailable()
            throws Exception {

        brokerAnswers(failure());

        register(tenantId, UUID.randomUUID(), productId, "IN", 20)
                .andExpect(status().isCreated());

        publisher.publishPending();

        assertThat(publishedFlags()).containsExactly(false);
    }

    @Test
    void shouldStopAtTheFirstFailureAndResumeInOrder(
            CapturedOutput output
    ) throws Exception {

        for (int quantity : List.of(1, 2, 3)) {
            register(tenantId, UUID.randomUUID(), productId, "IN", quantity)
                    .andExpect(status().isCreated());
        }

        brokerAnswers(success(), failure());

        publisher.publishPending();

        assertThat(publishedFlags()).containsExactly(true, false, false);
        verify(kafka, times(2))
                .send(anyString(), anyString(), anyString());
        assertThat(output)
                .containsOnlyOnce("was not published")
                // Only the event has this field, not the REST responses.
                .doesNotContain("movementType");

        clearInvocations(kafka);
        brokerAnswers(success());

        publisher.publishPending();

        assertThat(publishedFlags()).containsExactly(true, true, true);

        ArgumentCaptor<String> payloads =
                ArgumentCaptor.forClass(String.class);
        verify(kafka, times(2)).send(
                eq("inventory.stock-changed.v1"),
                eq(tenantId + ":" + productId),
                payloads.capture()
        );
        assertThat(payloads.getAllValues())
                .extracting(json -> mapper.readTree(json)
                        .at("/payload/quantityAfter").asInt())
                .containsExactly(3, 6);
    }

    @Test
    void shouldKeepAcknowledgedRowsWhenSendItselfThrows()
            throws Exception {

        for (int quantity : List.of(1, 2)) {
            register(tenantId, UUID.randomUUID(), productId, "IN", quantity)
                    .andExpect(status().isCreated());
        }

        // Thrown when the producer cannot resolve the broker address.
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(success())
                .thenThrow(new KafkaException("Simulated"));

        publisher.publishPending();

        assertThat(publishedFlags()).containsExactly(true, false);
    }

    @Test
    void shouldLeaveNoEventWhenTheTransactionRollsBack() {

        var command = new MovementCommand(
                UUID.randomUUID(), productId, MovementType.IN, 5
        );

        transaction.executeWithoutResult(status -> {
            repository.applyMovement(
                    tenantId,
                    command,
                    new CatalogProduct(true, null, null),
                    Instant.now()
            );
            assertThat(outboxRows(tenantId)).isEqualTo(1);
            status.setRollbackOnly();
        });

        assertThat(outboxRows(tenantId)).isZero();
        assertThat(repository.findMovement(tenantId, command.movementId()))
                .isEmpty();
    }

    @SafeVarargs
    private void brokerAnswers(
            CompletableFuture<SendResult<String, String>> first,
            CompletableFuture<SendResult<String, String>>... next
    ) {
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(first, next);
    }

    private static CompletableFuture<SendResult<String, String>> success() {
        return CompletableFuture.completedFuture(null);
    }

    private static CompletableFuture<SendResult<String, String>> failure() {
        return CompletableFuture.failedFuture(
                new IllegalStateException("Simulated broker failure")
        );
    }

    private List<Boolean> publishedFlags() {
        return jdbc.sql("""
                SELECT published_at IS NOT NULL
                FROM outbox_events
                ORDER BY id
                """)
                .query(Boolean.class)
                .list();
    }
}
