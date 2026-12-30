package com.stockflow.notification.integration;

import com.stockflow.notification.adapter.in.messaging.NotificationRequestListener;
import com.stockflow.notification.application.port.in.NotificationUseCase;
import com.stockflow.notification.application.port.out.EmailSender;
import com.stockflow.notification.domain.model.LowStockNotification;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** REST behavior with events disabled, as by default. */
class NotificationApiTest extends NotificationTestSupport {
    @Autowired NotificationUseCase service;
    @Autowired ApplicationContext context;
    @MockitoBean EmailSender emails;

    /** Leaves the delivery pending without an attempt. */
    private LowStockNotification receive(UUID owner, long quantity) {
        var request = new LowStockNotification(UUID.randomUUID(), owner, UUID.randomUUID(), UUID.randomUUID(),
                null, null, quantity, 10, Instant.now());
        service.receive(request);
        return request;
    }

    @Test
    void doesNotUseTheBrokerByDefault() {
        assertThat(context.getBeanNamesForType(NotificationRequestListener.class)).isEmpty();
    }

    @Test
    void aTenantStartsWithoutARecipient() throws Exception {
        assertThat(call(get(SETTINGS), tenant, READ, 200))
                .isEqualTo(json.readTree("{\"recipientEmail\":null,\"enabled\":false,\"updatedAt\":null}"));
    }

    @Test
    void replacesBothSettings() throws Exception {
        var saved = ok(save("{\"recipientEmail\":\" stock@example.com \",\"enabled\":true}"));
        assertThat(saved.get("recipientEmail").asText()).isEqualTo("stock@example.com");
        assertThat(saved.get("enabled").asBoolean()).isTrue();
        assertThat(saved.hasNonNull("updatedAt")).isTrue();
        assertThat(ok(get(SETTINGS))).isEqualTo(saved);

        assertThat(configure("other@example.com", false).get("recipientEmail").asText())
                .isEqualTo("other@example.com");
        // A body without a recipient removes it.
        ok(save("{\"enabled\":false}"));
        assertThat(ok(get(SETTINGS)).get("recipientEmail").isNull()).isTrue();
    }

    @Test
    void rejectsInvalidSettingsAndKeepsTheOldOnes() throws Exception {
        var saved = configure("stock@example.com", true);
        for (String invalid : List.of("", "{", "[]", "null", "{}", "{\"enabled\":true}",
                "{\"recipientEmail\":\"a@example.com\"}",
                "{\"recipientEmail\":\"a@example.com\",\"enabled\":null}",
                "{\"recipientEmail\":\"a@example.com\",\"enabled\":\"maybe\"}",
                "{\"recipientEmail\":null,\"enabled\":true}",
                "{\"recipientEmail\":\"\",\"enabled\":false}",
                "{\"recipientEmail\":\"invalid\",\"enabled\":true}",
                "{\"recipientEmail\":\"a@example.com,b@example.com\",\"enabled\":true}",
                "{\"recipientEmail\":\"a@example.com\\r\\nBcc: b@example.com\",\"enabled\":true}",
                "{\"recipientEmail\":[\"a@example.com\"],\"enabled\":true}",
                "{\"recipientEmail\":\"a@example.com\",\"enabled\":true,\"tenantId\":\"x\"}",
                "{\"recipientEmail\":\"" + "a".repeat(250) + "@example.com\",\"enabled\":true}")) {
            var error = call(save(invalid), tenant, WRITE, 400);
            assertThat(error.get("code").asText()).as(invalid).isEqualTo("INVALID_REQUEST");
            assertThat(error.hasNonNull("correlationId")).isTrue();
        }
        assertThat(ok(get(SETTINGS))).isEqualTo(saved);
    }

    @Test
    void listsNewestFirstWithFilterAndPages() throws Exception {
        for (int quantity : List.of(1, 2)) service.attempt(receive(tenant, quantity));
        configure(recipient, true);
        service.attempt(receive(tenant, 3));
        receive(tenant, 4);

        var all = ok(get(NOTIFICATIONS));
        assertThat(all.findValuesAsText("quantity")).containsExactly("4", "3", "2", "1");
        assertThat(all.findValuesAsText("status")).containsExactly("PENDING", "SENT", "SKIPPED", "SKIPPED");
        assertThat(ok(get(NOTIFICATIONS).param("status", "SKIPPED")).findValuesAsText("quantity"))
                .containsExactly("2", "1");
        assertThat(ok(get(NOTIFICATIONS).param("status", "FAILED")).size()).isZero();
        var page = ok(get(NOTIFICATIONS).param("limit", "2").param("offset", "1"));
        assertThat(page.findValuesAsText("quantity")).containsExactly("3", "2");

        var sent = ok(get(NOTIFICATIONS + "/" + all.get(1).get("id").asText()));
        assertThat(sent).isEqualTo(all.get(1));
        Set<String> fields = new TreeSet<>();
        sent.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("alertId", "attempts", "createdAt", "id", "lastError", "productId",
                "productName", "productSku", "quantity", "recipientEmail", "sentAt", "status", "threshold",
                "updatedAt");
    }

    @Test
    void isolatesTenants() throws Exception {
        UUID other = UUID.randomUUID();
        configure(recipient, true);
        String id = receive(tenant, 5).messageId().toString();

        assertThat(call(get(SETTINGS), other, READ, 200).get("recipientEmail").isNull()).isTrue();
        assertThat(call(get(NOTIFICATIONS), other, READ, 200).size()).isZero();
        assertThat(call(get(NOTIFICATIONS + "/" + id), other, READ, 404).get("code").asText())
                .isEqualTo("NOTIFICATION_NOT_FOUND");

        call(save("{\"recipientEmail\":\"other@example.com\",\"enabled\":true}"), other, WRITE, 200);
        assertThat(ok(get(SETTINGS)).get("recipientEmail").asText()).isEqualTo(recipient);
    }

    @Test
    void requiresAuthenticationAndScopes() throws Exception {
        String id = receive(tenant, 5).messageId().toString();
        for (String path : List.of(NOTIFICATIONS, SETTINGS, NOTIFICATIONS + "/" + id)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            assertThat(call(get(path), tenant, "alerts.read notifications.write", 403).get("code").asText())
                    .isEqualTo("FORBIDDEN");
            call(get(path), tenant, READ, 200);
        }
        String body = "{\"recipientEmail\":\"a@example.com\",\"enabled\":true}";
        mvc.perform(save(body)).andExpect(status().isUnauthorized());
        call(save(body), tenant, READ, 403);
        call(post(NOTIFICATIONS), tenant, WRITE, 403);
        assertThat(ok(get(SETTINGS)).get("enabled").asBoolean()).isFalse();
    }

    @Test
    void rejectsInvalidFiltersPaginationAndIds() throws Exception {
        for (var invalid : List.of(List.of("status", "DONE"), List.of("limit", "0"), List.of("limit", "101"),
                List.of("limit", "many"), List.of("offset", "-1"), List.of("offset", "10001"))) {
            assertThat(call(get(NOTIFICATIONS).param(invalid.get(0), invalid.get(1)), tenant, READ, 400)
                    .get("code").asText()).isEqualTo("INVALID_REQUEST");
        }
        call(get(NOTIFICATIONS + "/invalid"), tenant, READ, 400);
        call(get(NOTIFICATIONS + "/" + UUID.randomUUID()), tenant, READ, 404);
        call(get(NOTIFICATIONS).param("limit", "100").param("offset", "10000"), tenant, READ, 200);
    }
}
