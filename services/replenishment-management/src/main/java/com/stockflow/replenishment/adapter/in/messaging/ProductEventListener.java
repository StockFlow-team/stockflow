package com.stockflow.replenishment.adapter.in.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stockflow.replenishment.application.port.in.ReplenishmentUseCase;
import jakarta.validation.Validator;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaUtils;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@ConditionalOnProperty(name = "stockflow.events.enabled", havingValue = "true")
public class ProductEventListener {
    static final String CONTAINER_ID = "product-events";

    private static final String STOCK_TOPIC = "inventory.stock-changed.v1";
    private static final String THRESHOLD_TOPIC = "monitoring.threshold-reached.v1";

    private static final Logger log = LoggerFactory.getLogger(ProductEventListener.class);

    // The contract requires ignoring unknown fields, unlike the REST mapper.
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    private final ReplenishmentUseCase service;
    private final Validator validator;

    public ProductEventListener(ReplenishmentUseCase service, Validator validator) {
        this.service = service;
        this.validator = validator;
    }

    // ProductEventConsumerStarter starts it, because Kafka may be unavailable at startup.
    @KafkaListener(id = CONTAINER_ID, groupId = "${spring.kafka.consumer.group-id}",
            topics = {STOCK_TOPIC, THRESHOLD_TOPIC}, autoStartup = "false")
    public void receive(ConsumerRecord<String, String> record) {
        if (record.topic().equals(STOCK_TOPIC)) {
            read(record, StockChangedMessage.class)
                    .map(StockChangedMessage::toStockChange).ifPresent(service::stockChanged);
        } else {
            read(record, ThresholdReachedMessage.class)
                    .map(ThresholdReachedMessage::toThresholdChange).ifPresent(service::thresholdChanged);
        }
    }

    // Retrying cannot fix an invalid message, so it is skipped. The payload is never logged.
    private <T> Optional<T> read(ConsumerRecord<String, String> record, Class<T> type) {
        String problem;
        try {
            var message = record.value() == null ? null : MAPPER.readValue(record.value(), type);
            if (message == null) {
                problem = "empty message";
            } else {
                var violations = validator.validate(message);
                if (violations.isEmpty()) return Optional.of(message);
                problem = "invalid " + violations.stream()
                        .map(violation -> violation.getPropertyPath().toString()).sorted().distinct().toList();
            }
        } catch (JsonProcessingException exception) {
            problem = "malformed JSON or wrong field type";
        }
        log.warn("Skipped product event {}: {}", KafkaUtils.format(record), problem);
        return Optional.empty();
    }
}
