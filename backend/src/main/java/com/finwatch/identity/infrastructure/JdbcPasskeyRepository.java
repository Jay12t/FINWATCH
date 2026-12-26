package com.finwatch.identity.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.webauthn.api.AuthenticatorTransport;
import org.springframework.security.web.webauthn.api.Bytes;
import org.springframework.security.web.webauthn.api.CredentialRecord;
import org.springframework.security.web.webauthn.api.ImmutableCredentialRecord;
import org.springframework.security.web.webauthn.api.ImmutablePublicKeyCose;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialType;
import org.springframework.security.web.webauthn.management.UserCredentialRepository;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.uuid;

/** Stores passkeys for Spring Security, and lists or removes them for the person they belong to. */
@Repository
public class JdbcPasskeyRepository implements UserCredentialRepository {
    private static final String RECORD = "SELECT user_id, credential_id, public_key, attestation_object, "
            + "signature_count, transports, backup_eligible, backup_state, name, created_at, last_used_at "
            + "FROM passkeys WHERE ";

    private final JdbcTemplate jdbcTemplate;

    JdbcPasskeyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void save(CredentialRecord passkey) {
        // A passkey never moves to another person, so only its use is updated.
        int updated = jdbcTemplate.update(
                "UPDATE passkeys SET signature_count = ?, last_used_at = ? WHERE credential_id = ? AND user_id = ?",
                passkey.getSignatureCount(), Timestamp.from(passkey.getLastUsed()),
                passkey.getCredentialId().getBytes(), passkey.getUserEntityUserId().getBytes());
        if (updated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO passkeys (id, user_id, credential_id, public_key, attestation_object, "
                            + "signature_count, transports, backup_eligible, backup_state, name) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    bytes(UUID.randomUUID()), passkey.getUserEntityUserId().getBytes(),
                    passkey.getCredentialId().getBytes(), passkey.getPublicKey().getBytes(),
                    passkey.getAttestationObject().getBytes(), passkey.getSignatureCount(),
                    passkey.getTransports().stream().map(AuthenticatorTransport::getValue).sorted()
                            .collect(Collectors.joining(",")),
                    passkey.isBackupEligible(), passkey.isBackupState(), passkey.getLabel());
        }
    }

    /** Locked, so that two sign-ins with one passkey check its counter one after the other. */
    @Override
    public CredentialRecord findByCredentialId(Bytes credentialId) {
        return jdbcTemplate.query(RECORD + "credential_id = ? FOR UPDATE",
                        (rs, rowNum) -> record(rs), (Object) credentialId.getBytes())
                .stream().findFirst().orElse(null);
    }

    @Override
    public List<CredentialRecord> findByUserId(Bytes userId) {
        return jdbcTemplate.query(RECORD + "user_id = ? ORDER BY created_at",
                (rs, rowNum) -> record(rs), (Object) userId.getBytes());
    }

    @Override
    public void delete(Bytes credentialId) {
        throw new UnsupportedOperationException("Remove a passkey through its owner.");
    }

    public Optional<String> findOwnerEmail(Bytes credentialId) {
        return jdbcTemplate.queryForList(
                "SELECT u.email FROM passkeys p JOIN users u ON u.id = p.user_id WHERE p.credential_id = ?",
                String.class, (Object) credentialId.getBytes()).stream().findFirst();
    }

    public List<Passkey> findAll(UUID userId) {
        return jdbcTemplate.query(
                "SELECT id, name, backup_state, created_at, last_used_at FROM passkeys "
                        + "WHERE user_id = ? ORDER BY created_at, id",
                (rs, rowNum) -> new Passkey(
                        uuid(rs.getBytes("id")),
                        rs.getString("name"),
                        rs.getBoolean("backup_state"),
                        rs.getTimestamp("created_at").toInstant(),
                        instant(rs.getTimestamp("last_used_at"))),
                (Object) bytes(userId));
    }

    public boolean remove(UUID userId, UUID passkeyId) {
        return jdbcTemplate.update("DELETE FROM passkeys WHERE id = ? AND user_id = ?",
                bytes(passkeyId), bytes(userId)) == 1;
    }

    public void removeAll(UUID userId) {
        jdbcTemplate.update("DELETE FROM passkeys WHERE user_id = ?", (Object) bytes(userId));
    }

    private static CredentialRecord record(ResultSet rs) throws SQLException {
        Instant created = rs.getTimestamp("created_at").toInstant();
        Instant lastUsed = instant(rs.getTimestamp("last_used_at"));
        return ImmutableCredentialRecord.builder()
                .credentialType(PublicKeyCredentialType.PUBLIC_KEY)
                .userEntityUserId(new Bytes(rs.getBytes("user_id")))
                .credentialId(new Bytes(rs.getBytes("credential_id")))
                .publicKey(new ImmutablePublicKeyCose(rs.getBytes("public_key")))
                .attestationObject(new Bytes(rs.getBytes("attestation_object")))
                .signatureCount(rs.getLong("signature_count"))
                // FINWATCH accepts a passkey only when the device checked the person.
                .uvInitialized(true)
                .transports(Arrays.stream(rs.getString("transports").split(","))
                        .filter(value -> !value.isEmpty())
                        .map(AuthenticatorTransport::valueOf)
                        .collect(Collectors.toSet()))
                .backupEligible(rs.getBoolean("backup_eligible"))
                .backupState(rs.getBoolean("backup_state"))
                .label(rs.getString("name"))
                .created(created)
                .lastUsed(lastUsed == null ? created : lastUsed)
                .build();
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    /** {@code synced} means the device's maker keeps a copy, such as in iCloud Keychain. */
    public record Passkey(UUID id, String name, boolean synced, Instant createdAt, Instant lastUsedAt) {
    }
}
