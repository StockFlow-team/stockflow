package com.stockflow.alert.adapter.in.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stockflow.alert.application.port.in.AlertUseCase;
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
public class ThresholdEventListener {
    static final String CONTAINER_ID = "threshold-reached";

    private static final Logger log = LoggerFactory.getLogger(ThresholdEventListener.class);

    // The contract requires ignoring unknown fields, unlike the REST mapper.
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    private final AlertUseCase service;
    private final Validator validator;

    public ThresholdEventListener(AlertUseCase service, Validator validator) {
        this.service = service;
        this.validator = validator;
    }

    // ThresholdConsumerStarter starts it, because Kafka may be unavailable at startup.
    @KafkaListener(id = CONTAINER_ID, groupId = "${spring.kafka.consumer.group-id}",
            topics = "monitoring.threshold-reached.v1", autoStartup = "false")
    public void receive(ConsumerRecord<String, String> record) {
        read(record).map(ThresholdReachedMessage::toThresholdChange).ifPresent(service::thresholdChanged);
    }

    // Retrying cannot fix an invalid message, so it is skipped. The payload is never logged.
    private Optional<ThresholdReachedMessage> read(ConsumerRecord<String, String> record) {
        String problem;
        try {
            var message = record.value() == null ? null
                    : MAPPER.readValue(record.value(), ThresholdReachedMessage.class);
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
        log.warn("Skipped threshold event {}: {}", KafkaUtils.format(record), problem);
        return Optional.empty();
    }
}
