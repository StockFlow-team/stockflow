package com.stockflow.identity.adapter.out.persistence;

import com.stockflow.identity.application.port.out.IdentityRepository;
import com.stockflow.identity.domain.model.Email;
import com.stockflow.identity.domain.model.Identity;
import com.stockflow.identity.domain.model.Role;
import com.stockflow.identity.domain.model.Status;
import com.stockflow.identity.domain.model.TenantMembership;
import com.stockflow.identity.domain.model.User;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcIdentityRepository implements IdentityRepository {
    private static final String PROFILE = """
            u.id, u.email, u.display_name, u.status AS user_status,
            m.id AS membership_id, m.tenant_id, m.role, m.status AS membership_status
            FROM users u JOIN tenant_memberships m ON m.user_id = u.id
            """;

    private final JdbcClient jdbc;

    public JdbcIdentityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public boolean create(Identity identity, String passwordHash) {
        User user = identity.user();
        int inserted = jdbc.sql("""
                INSERT INTO users (id, email, password_hash, display_name, status)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (email) DO NOTHING
                """).params(user.id(), user.email().value(), passwordHash, user.displayName(),
                        user.status().name()).update();
        if (inserted == 0) {
            return false;
        }

        TenantMembership membership = identity.membership();
        jdbc.sql("""
                INSERT INTO tenant_memberships (id, user_id, tenant_id, role, status)
                VALUES (?, ?, ?, ?, ?)
                """).params(membership.id(), user.id(), membership.tenantId(),
                        membership.role().name(), membership.status().name()).update();
        return true;
    }

    @Override
    public Optional<Credentials> findCredentials(Email email) {
        return jdbc.sql("SELECT u.password_hash, " + PROFILE +
                        "WHERE u.email = ? AND m.status = 'ACTIVE'")
                .param(email.value())
                .query((row, index) -> new Credentials(map(row), row.getString("password_hash")))
                .optional();
    }

    @Override
    public Optional<Identity> find(UUID userId, UUID tenantId) {
        return jdbc.sql("SELECT " + PROFILE + "WHERE u.id = ? AND m.tenant_id = ?")
                .params(userId, tenantId)
                .query((row, index) -> map(row))
                .optional();
    }

    private static Identity map(ResultSet row) throws SQLException {
        User user = new User(row.getObject("id", UUID.class), new Email(row.getString("email")),
                row.getString("display_name"), Status.valueOf(row.getString("user_status")));
        TenantMembership membership = new TenantMembership(row.getObject("membership_id", UUID.class),
                user.id(), row.getObject("tenant_id", UUID.class), Role.valueOf(row.getString("role")),
                Status.valueOf(row.getString("membership_status")));
        return new Identity(user, membership);
    }
}
