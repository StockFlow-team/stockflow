package com.stockflow.notification.domain;

import com.stockflow.notification.domain.model.NotificationSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationSettingsTest {
    // 254 characters: 64 before the @, and three full labels plus a short one after it.
    private static final String LONGEST = "a".repeat(64) + "@" + ("b".repeat(61) + ".").repeat(3) + "com";

    @ParameterizedTest
    @ValueSource(strings = {"warehouse@example.com", "first.last+low-stock@mail.example.co", "o'neil@example.com",
            "a@b.co", "user@xn--bcher-kva.example"})
    void acceptsOneAddress(String email) {
        assertThat(new NotificationSettings(email, true, null).activeRecipient()).contains(email);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "a", "a@", "@example.com", "a@example", "a@@example.com", "a b@example.com",
            "a@example.com,b@example.com", "a@example.com b@example.com", "A <a@example.com>", "\"a b\"@example.com",
            "a@example.com\nBcc: b@example.com", "a@example.com\r\n", ".a@example.com", "a..b@example.com",
            "a@-example.com", "a@example..com", "ñ@example.com"})
    void rejectsAnythingElse(String email) {
        for (boolean enabled : new boolean[]{true, false}) {
            assertThatThrownBy(() -> new NotificationSettings(email, enabled, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void limitsTheLength() {
        assertThat(LONGEST).hasSize(254);
        assertThat(new NotificationSettings(LONGEST, true, null).recipientEmail()).isEqualTo(LONGEST);
        assertThatThrownBy(() -> new NotificationSettings(LONGEST + "x", true, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NotificationSettings("a".repeat(65) + "@example.com", true, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void notifiesOnlyWhenEnabled() {
        assertThat(NotificationSettings.NONE.activeRecipient()).isEmpty();
        assertThat(new NotificationSettings("a@example.com", false, null).activeRecipient()).isEmpty();
        assertThatThrownBy(() -> new NotificationSettings(null, true, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
