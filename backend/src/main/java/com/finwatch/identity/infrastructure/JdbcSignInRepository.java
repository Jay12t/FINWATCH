package com.finwatch.identity.infrastructure;

import com.finwatch.identity.application.SignInHistory.Action;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.uuid;

@Repository
public class JdbcSignInRepository {
    private static final String ADD =
            "INSERT INTO identity_audit_events (id, tenant_id, user_id, action, details) "
                    + "SELECT ?, m.tenant_id, u.id, ?, JSON_OBJECT('device', ?) FROM users u "
                    + "JOIN tenant_memberships m ON m.user_id = u.id AND m.status = 'ACTIVE' "
                    + "WHERE u.status = 'ACTIVE' AND ";
    private static final String FIRST = " ORDER BY m.created_at, m.id LIMIT 1";
    private static final String RECENT = "created_at >= CURRENT_TIMESTAMP(6) - INTERVAL 90 DAY";

    private final JdbcTemplate jdbcTemplate;

    JdbcSignInRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void addForUser(UUID id, UUID userId, Action action, String device) {
        jdbcTemplate.update(ADD + "u.id = ?" + FIRST, bytes(id), action.name(), device, bytes(userId));
    }

    public void addForEmail(UUID id, String email, Action action, String device) {
        jdbcTemplate.update(ADD + "u.email = ?" + FIRST, bytes(id), action.name(), device, email);
    }

    /** Password and passkey changes stay, as part of the account's own record. */
    public void removeOldSignIns(UUID userId) {
        jdbcTemplate.update("DELETE FROM identity_audit_events WHERE user_id = ? AND NOT (" + RECENT + ") "
                        + "AND action IN ('SIGNED_IN', 'SIGNED_IN_WITH_PASSKEY', 'SIGN_IN_FAILED')",
                (Object) bytes(userId));
    }

    public List<Event> findEvents(UUID userId) {
        return jdbcTemplate.query(
                "SELECT id, action, details ->> '$.device' AS device, created_at FROM identity_audit_events "
                        + "WHERE user_id = ? AND " + RECENT + " AND action IN ('SIGNED_IN', "
                        + "'SIGNED_IN_WITH_PASSKEY', 'PASSWORD_CHANGED', 'PASSWORD_RESET', 'PASSKEY_ADDED', "
                        + "'PASSKEY_REMOVED') ORDER BY created_at DESC, id LIMIT 30",
                (rs, rowNum) -> new Event(
                        uuid(rs.getBytes("id")),
                        Action.valueOf(rs.getString("action")),
                        rs.getString("device"),
                        rs.getTimestamp("created_at").toInstant(),
                        1),
                (Object) bytes(userId));
    }

    /** One row for each day and device, dated by its latest attempt. */
    public List<Event> countFailures(UUID userId) {
        return jdbcTemplate.query(
                "SELECT device, MAX(created_at) AS latest, COUNT(*) AS attempts FROM ("
                        + "SELECT details ->> '$.device' AS device, created_at FROM identity_audit_events "
                        + "WHERE user_id = ? AND action = 'SIGN_IN_FAILED' AND " + RECENT + ") failures "
                        + "GROUP BY DATE(created_at), device ORDER BY latest DESC LIMIT 20",
                (rs, rowNum) -> new Event(
                        null,
                        Action.SIGN_IN_FAILED,
                        rs.getString("device"),
                        rs.getTimestamp("latest").toInstant(),
                        rs.getInt("attempts")),
                (Object) bytes(userId));
    }

    public record Event(UUID id, Action action, String device, Instant at, int count) {
    }
}
