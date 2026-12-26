package com.finwatch.identity.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.LocalDate;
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

    /** A place is kept for a day for someone who has not confirmed their email yet. */
    public int countPeople() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE status <> 'PENDING_VERIFICATION' "
                        + "OR created_at > CURRENT_TIMESTAMP(6) - INTERVAL 1 DAY",
                Integer.class);
        return count == null ? 0 : count;
    }

    public boolean emailExists(String email) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        return count != null && count > 0;
    }

    public void createUser(
            UUID id,
            String email,
            String displayName,
            String passwordHash,
            LocalDate dateOfBirth,
            String countryCode,
            String termsVersion,
            String privacyVersion) {
        jdbcTemplate.update(
                "INSERT INTO users (id, email, display_name, password_hash, status, date_of_birth, "
                        + "country_code, profile_completed_at, terms_accepted_at, terms_version, privacy_accepted_at, privacy_version) "
                        + "VALUES (?, ?, ?, ?, 'PENDING_VERIFICATION', ?, ?, CURRENT_TIMESTAMP(6), "
                        + "CURRENT_TIMESTAMP(6), ?, "
                        + "CURRENT_TIMESTAMP(6), ?)",
                bytes(id), email, displayName, passwordHash, dateOfBirth, countryCode,
                termsVersion, privacyVersion);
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

    public void invalidateEmailVerificationCodes(UUID userId) {
        jdbcTemplate.update(
                "UPDATE email_verification_codes SET consumed_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE user_id = ? AND consumed_at IS NULL",
                bytes(userId));
    }

    public void createEmailVerificationCode(
            UUID id, UUID userId, String codeHash, LocalDateTime expiresAt) {
        jdbcTemplate.update(
                "INSERT INTO email_verification_codes (id, user_id, code_hash, expires_at) "
                        + "VALUES (?, ?, ?, ?)",
                bytes(id), bytes(userId), codeHash, Timestamp.valueOf(expiresAt));
    }

    public Optional<VerificationCodeRecord> findLatestEmailVerificationCode(UUID userId) {
        List<VerificationCodeRecord> codes = jdbcTemplate.query(
                "SELECT id, code_hash, attempt_count, expires_at "
                        + "FROM email_verification_codes "
                        + "WHERE user_id = ? AND consumed_at IS NULL "
                        + "ORDER BY created_at DESC LIMIT 1 FOR UPDATE",
                (rs, rowNum) -> new VerificationCodeRecord(
                        uuid(rs.getBytes("id")),
                        rs.getString("code_hash"),
                        rs.getInt("attempt_count"),
                        rs.getTimestamp("expires_at").toLocalDateTime()),
                bytes(userId));
        return codes.stream().findFirst();
    }

    public int incrementEmailVerificationCodeAttempts(UUID codeId) {
        return jdbcTemplate.update(
                "UPDATE email_verification_codes SET attempt_count = attempt_count + 1, "
                        + "consumed_at = CASE WHEN attempt_count + 1 >= 3 "
                        + "THEN CURRENT_TIMESTAMP(6) ELSE consumed_at END "
                        + "WHERE id = ? AND consumed_at IS NULL AND attempt_count < 3",
                bytes(codeId));
    }

    public int consumeEmailVerificationCode(UUID codeId) {
        return jdbcTemplate.update(
                "UPDATE email_verification_codes SET consumed_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE id = ? AND consumed_at IS NULL AND expires_at > CURRENT_TIMESTAMP(6)",
                bytes(codeId));
    }

    public int countEmailVerificationCodesSince(UUID userId, LocalDateTime since) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_verification_codes WHERE user_id = ? AND created_at >= ?",
                Integer.class,
                bytes(userId),
                Timestamp.valueOf(since));
        return count == null ? 0 : count;
    }

    public Optional<LocalDateTime> latestEmailVerificationCodeCreatedAt(UUID userId) {
        List<LocalDateTime> createdAt = jdbcTemplate.query(
                "SELECT created_at FROM email_verification_codes WHERE user_id = ? "
                        + "ORDER BY created_at DESC LIMIT 1",
                (rs, rowNum) -> rs.getTimestamp("created_at").toLocalDateTime(),
                bytes(userId));
        return createdAt.stream().findFirst();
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

    public int incrementPasswordResetAttempts(UUID tokenId) {
        return jdbcTemplate.update(
                "UPDATE password_reset_tokens SET attempt_count = attempt_count + 1, "
                        + "consumed_at = CASE WHEN attempt_count + 1 >= 5 "
                        + "THEN CURRENT_TIMESTAMP(6) ELSE consumed_at END "
                        + "WHERE id = ? AND consumed_at IS NULL AND attempt_count < 5",
                bytes(tokenId));
    }

    /** Locks the user, so that simultaneous password changes and deletions happen one after another. */
    public Optional<String> lockPasswordHash(UUID userId) {
        return jdbcTemplate.queryForList(
                "SELECT password_hash FROM users WHERE id = ? AND status = 'ACTIVE' FOR UPDATE",
                String.class, bytes(userId)).stream().findFirst();
    }

    public void updatePassword(UUID userId, String passwordHash) {
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ?, credential_version = credential_version + 1, "
                        + "updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
                passwordHash, bytes(userId));
    }

    /** Ends every session of this person, because each one remembers the version it was opened with. */
    public void raiseCredentialVersion(UUID userId) {
        jdbcTemplate.update(
                "UPDATE users SET credential_version = credential_version + 1, "
                        + "updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
                (Object) bytes(userId));
    }

    /** Locks the user so that simultaneous country changes are recorded in order. */
    public Optional<String> lockCountryCode(UUID userId) {
        return jdbcTemplate.query(
                "SELECT country_code FROM users WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> Optional.ofNullable(rs.getString("country_code")),
                bytes(userId)).stream().findFirst().flatMap(code -> code);
    }

    public Optional<Residence> findResidence(UUID userId) {
        return jdbcTemplate.query(
                "SELECT u.country_code, c.currency_code FROM users u "
                        + "LEFT JOIN countries c ON c.code = u.country_code WHERE u.id = ?",
                (rs, rowNum) -> new Residence(rs.getString("country_code"), rs.getString("currency_code")),
                bytes(userId)).stream().findFirst();
    }

    public void auditCountry(UUID tenantId, UUID userId, String previous, String current) {
        jdbcTemplate.update(
                "INSERT INTO identity_audit_events (id, tenant_id, user_id, action, details) "
                        + "VALUES (?, ?, ?, ?, JSON_OBJECT('previousCountry', ?, 'country', ?))",
                bytes(UUID.randomUUID()),
                bytes(tenantId),
                bytes(userId),
                previous == null ? "COUNTRY_SELECTED" : "COUNTRY_CHANGED",
                previous,
                current);
    }

    public void updateCountryCode(UUID userId, String countryCode) {
        jdbcTemplate.update(
                "UPDATE users SET country_code = ?, profile_completed_at = CURRENT_TIMESTAMP(6), "
                        + "updated_at = CURRENT_TIMESTAMP(6) WHERE id = ? AND status = 'ACTIVE'",
                countryCode,
                bytes(userId));
    }

    public Optional<OnboardingRecord> findOnboardingRecord(UUID userId) {
        List<OnboardingRecord> records = jdbcTemplate.query(
                "SELECT u.country_code, u.profile_completed_at, u.identity_verification_status, "
                        + "CASE WHEN q.user_id IS NULL THEN FALSE ELSE TRUE END AS has_security_question "
                        + "FROM users u LEFT JOIN user_security_questions q ON q.user_id = u.id "
                        + "WHERE u.id = ? AND u.status = 'ACTIVE'",
                (rs, rowNum) -> new OnboardingRecord(
                        rs.getString("country_code"),
                        rs.getTimestamp("profile_completed_at") != null,
                        rs.getString("identity_verification_status"),
                        rs.getBoolean("has_security_question")),
                bytes(userId));
        return records.stream().findFirst();
    }

    public void saveSecurityQuestion(UUID userId, String questionId, String answerHash) {
        jdbcTemplate.update(
                "INSERT INTO user_security_questions (user_id, question_id, answer_hash) "
                        + "VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE question_id = VALUES(question_id), "
                        + "answer_hash = VALUES(answer_hash), updated_at = CURRENT_TIMESTAMP(6)",
                bytes(userId), questionId, answerHash);
    }

    public Optional<SecurityQuestionRecord> findSecurityQuestion(UUID userId) {
        List<SecurityQuestionRecord> questions = jdbcTemplate.query(
                "SELECT question_id, answer_hash FROM user_security_questions WHERE user_id = ?",
                (rs, rowNum) -> new SecurityQuestionRecord(
                        rs.getString("question_id"), rs.getString("answer_hash")),
                bytes(userId));
        return questions.stream().findFirst();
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

    static UUID uuid(byte[] value) {
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    public record TokenRecord(UUID id, UUID userId, LocalDateTime expiresAt, boolean consumed) {
    }

    public record VerificationCodeRecord(
            UUID id, String codeHash, int attemptCount, LocalDateTime expiresAt) {
    }

    public record SecurityQuestionRecord(String questionId, String answerHash) {
    }

    /** Both values are null until the user has chosen a country. */
    public record Residence(String countryCode, String currencyCode) {
    }

    public record OnboardingRecord(
            String countryCode, boolean profileComplete, String identityVerificationStatus,
            boolean securityQuestionConfigured) {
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
