package com.stockflow.identity.domain;

import com.stockflow.identity.domain.model.Email;
import com.stockflow.identity.domain.model.Identity;
import com.stockflow.identity.domain.model.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityTest {
    @Test
    void registrationGeneratesIndependentTenantAndOwner() {
        Identity first = Identity.register(new Email(" Alice@Example.Org "), " Alice ");
        Identity second = Identity.register(new Email("bob@example.org"), "Bob");
        assertThat(first.user().email().value()).isEqualTo("alice@example.org");
        assertThat(first.user().displayName()).isEqualTo("Alice");
        assertThat(first.membership().userId()).isEqualTo(first.user().id());
        assertThat(first.membership().tenantId()).isNotEqualTo(second.membership().tenantId());
        assertThat(first.membership().role()).isEqualTo(Role.OWNER);
        assertThat(first.active()).isTrue();
    }

    @Test
    void operationalScopesAreExplicit() {
        assertThat(Role.OWNER.scope()).isEqualTo("catalog.read catalog.write inventory.read inventory.write expiration.read expiration.write monitoring.read monitoring.write alerts.read alerts.write notifications.read notifications.write replenishment.read replenishment.write");
        assertThat(Role.MANAGER.scope()).isEqualTo("catalog.read inventory.read inventory.write expiration.read expiration.write monitoring.read monitoring.write alerts.read alerts.write notifications.read notifications.write replenishment.read replenishment.write");
        assertThat(Role.VIEWER.scope()).isEqualTo("catalog.read inventory.read expiration.read monitoring.read alerts.read notifications.read replenishment.read");
    }
}
