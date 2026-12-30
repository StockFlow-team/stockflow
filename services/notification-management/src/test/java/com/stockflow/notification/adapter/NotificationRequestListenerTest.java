package com.stockflow.notification.adapter;

import com.stockflow.notification.adapter.in.messaging.NotificationRequestListener;
import com.stockflow.notification.application.port.in.NotificationUseCase;
import com.stockflow.notification.domain.model.Delivery;
import com.stockflow.notification.domain.model.LowStockNotification;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NotificationRequestListenerTest {

    @Test
    void aStoppingServiceReturnsItsMessageInsteadOfWaiting() throws Exception {
        var service = mock(NotificationUseCase.class);
        // The next attempt is one hour away.
        when(service.receive(any())).thenAnswer(call -> Delivery.open(
                call.getArgument(0, LowStockNotification.class), Instant.now().plus(Duration.ofHours(1))));
        var message = new Message(Files.readAllBytes(
                Path.of("../../contracts/messages/notifications/send.v1.example.json")));

        var context = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("stockflow.events.enabled=true").applyTo(context);
        context.registerBean(NotificationRequestListener.class, () -> new NotificationRequestListener(service,
                Validation.buildDefaultValidatorFactory().getValidator(), Duration.ofHours(1)));
        context.refresh();
        var listener = context.getBean(NotificationRequestListener.class);

        var processing = CompletableFuture.runAsync(() -> listener.onMessage(message));
        verify(service, timeout(5_000)).receive(any());
        context.close();

        assertThat(processing).failsWithin(5, TimeUnit.SECONDS).withThrowableThat()
                .withCauseInstanceOf(ImmediateRequeueAmqpException.class);
        verify(service, never()).attempt(any());
    }
}
