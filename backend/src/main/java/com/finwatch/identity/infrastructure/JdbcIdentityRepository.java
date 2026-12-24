package com.finwatch.identity.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcIdentityRepository {
    private final JdbcTemplate jdbcTemplate;

    public JdbcIdentityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean emailExists(String email) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        return count != null && count > 0;
    }

    public void createUser(UUID id, String email, String displayName, String passwordHash) {
        jdbcTemplate.update(
                "INSERT INTO users (id, email, display_name, password_hash, status) "
                        + "VALUES (?, ?, ?, ?, 'PENDING_VERIFICATION')",
                bytes(id), email, displayName, passwordHash);
    }

    public void createPersonalTenant(UUID id, String name) {
        jdbcTemplate.update(
                "INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(id), name);
    }

    public void createMembership(UUID id, UUID tenantId, UUID userId) {
        jdbcTemplate.update(
                "INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                        + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')",
                bytes(id), bytes(tenantId), bytes(userId));
    }

    public void createEmailVerificationToken(UUID id, UUID userId, byte[] tokenHash, LocalDateTime expiresAt) {
        jdbcTemplate.update(
                "INSERT INTO email_verification_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
                bytes(id), bytes(userId), tokenHash, Timestamp.valueOf(expiresAt));
    }

    public Optional<TokenRecord> findEmailVerificationToken(byte[] tokenHash) {
        return findToken(
                "SELECT id, user_id, expires_at, consumed_at FROM email_verification_tokens WHERE token_hash = ?",
                tokenHash);
    }

    public int consumeEmailVerificationToken(UUID tokenId) {
        return jdbcTemplate.update(
                "UPDATE email_verification_tokens SET consumed_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE id = ? AND consumed_at IS NULL AND expires_at > CURRENT_TIMESTAMP(6)",
                bytes(tokenId));
    }

    public void activateUser(UUID userId) {
        jdbcTemplate.update(
                "UPDATE users SET status = 'ACTIVE', email_verified_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE id = ? AND status = 'PENDING_VERIFICATION'",
                bytes(userId));
    }

    public Optional<UserRecord> findUserByEmail(String email) {
        List<UserRecord> users = jdbcTemplate.query(
                "SELECT u.id, u.email, u.display_name, u.password_hash, u.status, u.credential_version, "
                        + "m.tenant_id, m.role "
                        + "FROM users u "
                        + "JOIN tenant_memberships m ON m.user_id = u.id AND m.status = 'ACTIVE' "
                        + "JOIN tenants t ON t.id = m.tenant_id AND t.tenant_type = 'PERSONAL' "
                        + "WHERE u.email = ? ORDER BY m.created_at LIMIT 1",
                (rs, rowNum) -> new UserRecord(
                        uuid(rs.getBytes("id")),
                        rs.getString("email"),
                        rs.getString("display_name"),
                        rs.getString("password_hash"),
                        rs.getString("status"),
                        rs.getInt("credential_version"),
                        uuid(rs.getBytes("tenant_id")),
                        rs.getString("role")),
                email);
        return users.stream().findFirst();
    }

    public Optional<Integer> findCredentialVersion(UUID userId) {
        List<Integer> versions = jdbcTemplate.query(
                "SELECT credential_version FROM users WHERE id = ?",
                (rs, rowNum) -> rs.getInt("credential_version"),
                bytes(userId));
        return versions.stream().findFirst();
    }

    public void createPasswordResetToken(UUID id, UUID userId, byte[] tokenHash, LocalDateTime expiresAt) {
        jdbcTemplate.update(
                "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
                bytes(id), bytes(userId), tokenHash, Timestamp.valueOf(expiresAt));
    }

    public Optional<TokenRecord> findPasswordResetToken(byte[] tokenHash) {
        return findToken(
                "SELECT id, user_id, expires_at, consumed_at FROM password_reset_tokens WHERE token_hash = ?",
                tokenHash);
    }

    public int consumePasswordResetToken(UUID tokenId) {
        return jdbcTemplate.update(
                "UPDATE password_reset_tokens SET consumed_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE id = ? AND consumed_at IS NULL AND expires_at > CURRENT_TIMESTAMP(6)",
                bytes(tokenId));
    }

    public void updatePassword(UUID userId, String passwordHash) {
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ?, credential_version = credential_version + 1, "
                        + "updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
                passwordHash, bytes(userId));
    }

    private Optional<TokenRecord> findToken(String sql, byte[] tokenHash) {
        List<TokenRecord> tokens = jdbcTemplate.query(sql,
                (rs, rowNum) -> new TokenRecord(
                        uuid(rs.getBytes("id")),
                        uuid(rs.getBytes("user_id")),
                        rs.getTimestamp("expires_at").toLocalDateTime(),
                        rs.getTimestamp("consumed_at") != null),
                tokenHash);
        return tokens.stream().findFirst();
    }

    public static byte[] bytes(UUID value) {
        return ByteBuffer.allocate(16)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array();
    }

    private static UUID uuid(byte[] value) {
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    public record TokenRecord(UUID id, UUID userId, LocalDateTime expiresAt, boolean consumed) {
    }

    public record UserRecord(
            UUID id,
            String email,
            String displayName,
            String passwordHash,
            String status,
            int credentialVersion,
            UUID tenantId,
            String role) {
    }
}
