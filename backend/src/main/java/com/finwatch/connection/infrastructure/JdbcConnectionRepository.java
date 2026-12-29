package com.finwatch.connection.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.account.domain.AccountType;
import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.connection.domain.ProviderConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;

@Repository
@Transactional
public class JdbcConnectionRepository {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int BUSY_MINUTES = 5;
    // Read as a moment in time, so the answer does not depend on the time zone of the database session.
    private static final String SELECT =
            "SELECT link.*, UNIX_TIMESTAMP(link.last_synced_at) AS synced_seconds, institution.name AS institution_name "
                    + "FROM provider_connections link JOIN country_institutions institution "
                    + "ON institution.country_code = link.country_code AND institution.code = link.institution_code ";
    private static final String OWNED = "tenant_id = ? AND user_id = ? AND id = ?";

    private final JdbcTemplate jdbcTemplate;

    JdbcConnectionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public UUID create(
            UUID tenantId, UUID userId, UUID consentId, String providerCode, String countryCode, String institutionCode) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO provider_connections (id, tenant_id, user_id, consent_id, provider_code, country_code, "
                        + "institution_code) VALUES (?, ?, ?, ?, ?, ?, ?)",
                bytes(id), bytes(tenantId), bytes(userId), bytes(consentId), providerCode, countryCode, institutionCode);
        return id;
    }

    /** Uses a new consent for a connection whose permission ended. */
    public void renew(ProviderConnection connection, UUID consentId) {
        jdbcTemplate.update("UPDATE provider_connections SET consent_id = ? WHERE " + OWNED,
                bytes(consentId), bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id()));
    }

    /** Oldest first, without the ones that were disconnected. */
    public List<ProviderConnection> findOpen(UUID tenantId, UUID userId) {
        return jdbcTemplate.query(SELECT + "WHERE link.tenant_id = ? AND link.user_id = ? "
                        + "AND link.status <> 'DISCONNECTED' ORDER BY link.created_at, link.id",
                (rs, rowNum) -> connection(rs), bytes(tenantId), bytes(userId));
    }

    public Optional<ProviderConnection> find(UUID tenantId, UUID userId, UUID id) {
        return jdbcTemplate.query(
                SELECT + "WHERE link.tenant_id = ? AND link.user_id = ? AND link.id = ? "
                        + "AND link.status <> 'DISCONNECTED'",
                (rs, rowNum) -> connection(rs), bytes(tenantId), bytes(userId), bytes(id)).stream().findFirst();
    }

    /** Locks every open connection of a person in one order, so that only one matching runs at a time. */
    public void lockAll(UUID tenantId, UUID userId) {
        jdbcTemplate.query("SELECT id FROM provider_connections WHERE tenant_id = ? AND user_id = ? "
                        + "AND status <> 'DISCONNECTED' ORDER BY id FOR UPDATE", rs -> { }, bytes(tenantId), bytes(userId));
    }

    /** Follows an account the person already had. */
    public void join(ProviderConnection connection, UUID linkedAccountId, UUID financialAccountId) {
        jdbcTemplate.update("UPDATE linked_accounts SET financial_account_id = ? WHERE tenant_id = ? "
                        + "AND connection_id = ? AND id = ? AND financial_account_id IS NULL",
                bytes(financialAccountId), bytes(connection.tenantId()), bytes(connection.id()), bytes(linkedAccountId));
    }

    /** Connections that still hold tokens although their consent has ended. */
    public List<ProviderConnection> findWithEndedConsent() {
        return jdbcTemplate.query(SELECT
                        + "JOIN consents consent ON consent.tenant_id = link.tenant_id AND consent.id = link.consent_id "
                        + "JOIN provider_connection_secrets secret ON secret.tenant_id = link.tenant_id "
                        + "AND secret.connection_id = link.id "
                        + "WHERE consent.status <> 'ACTIVE' OR consent.expires_at <= CURRENT_TIMESTAMP(6) LIMIT 200",
                (rs, rowNum) -> connection(rs));
    }

    /** Only the newest visit to the institution can be completed. */
    public void startAttempt(ProviderConnection connection, byte[] stateHash, String sealedVerifier, int minutes) {
        deleteFrom("provider_authorization_attempts", connection);
        jdbcTemplate.update(
                "INSERT INTO provider_authorization_attempts (state_hash, tenant_id, connection_id, sealed_verifier, "
                        + "expires_at) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP(6) + INTERVAL ? MINUTE)",
                stateHash, bytes(connection.tenantId()), bytes(connection.id()), sealedVerifier, minutes);
    }

    /** Returns an attempt once, and only to the person who started it. */
    public Optional<Attempt> takeAttempt(UUID tenantId, UUID userId, byte[] stateHash) {
        Optional<Attempt> attempt = jdbcTemplate.query(
                "SELECT attempt.connection_id, attempt.sealed_verifier, "
                        + "attempt.expires_at > CURRENT_TIMESTAMP(6) AS usable "
                        + "FROM provider_authorization_attempts attempt "
                        + "JOIN provider_connections link ON link.tenant_id = attempt.tenant_id "
                        + "AND link.id = attempt.connection_id AND link.status <> 'DISCONNECTED' "
                        + "WHERE attempt.state_hash = ? AND attempt.tenant_id = ? AND link.user_id = ? FOR UPDATE",
                (rs, rowNum) -> new Attempt(
                        uuid(rs.getBytes("connection_id")), rs.getString("sealed_verifier"), rs.getBoolean("usable")),
                stateHash, bytes(tenantId), bytes(userId)).stream().findFirst();
        attempt.ifPresent(found ->
                jdbcTemplate.update("DELETE FROM provider_authorization_attempts WHERE state_hash = ?", (Object) stateHash));
        return attempt.filter(Attempt::usable);
    }

    /** Locks the connection until the database transaction ends. False when it is no longer connected. */
    public boolean lockIn(ProviderConnection connection, Set<ConnectionStatus> statuses) {
        return jdbcTemplate.query("SELECT status FROM provider_connections WHERE " + OWNED + " FOR UPDATE",
                        (rs, rowNum) -> ConnectionStatus.valueOf(rs.getString("status")),
                        bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id()))
                .stream().anyMatch(statuses::contains);
    }

    public void activate(ProviderConnection connection, String sealedGrant, String providerReference) {
        saveGrant(connection, sealedGrant);
        jdbcTemplate.update("UPDATE provider_connections SET status = 'ACTIVE', provider_reference = ?, "
                        + "last_error = NULL, authorized_at = CURRENT_TIMESTAMP(6) WHERE " + OWNED,
                providerReference, bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id()));
    }

    public void saveGrant(ProviderConnection connection, String sealedGrant) {
        jdbcTemplate.update("INSERT INTO provider_connection_secrets (tenant_id, connection_id, sealed_grant) "
                        + "VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE sealed_grant = VALUES(sealed_grant)",
                bytes(connection.tenantId()), bytes(connection.id()), sealedGrant);
    }

    public Optional<String> findGrant(ProviderConnection connection) {
        return jdbcTemplate.queryForList("SELECT sealed_grant FROM provider_connection_secrets "
                        + "WHERE tenant_id = ? AND connection_id = ?",
                String.class, bytes(connection.tenantId()), bytes(connection.id())).stream().findFirst();
    }

    /** Deletes the tokens and keeps the connection, so that the person can approve again. */
    public void endPermission(ProviderConnection connection) {
        deleteFrom("provider_connection_secrets", connection);
        jdbcTemplate.update("UPDATE provider_connections SET status = 'NEEDS_RECONNECTING', update_waiting = FALSE "
                        + "WHERE " + OWNED + " AND status = 'ACTIVE'",
                bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id()));
    }

    /** Deletes everything the provider gave except what is already in the person's own records. */
    public void disconnect(ProviderConnection connection) {
        deleteFrom("provider_connection_secrets", connection);
        deleteFrom("provider_authorization_attempts", connection);
        deleteFrom("linked_accounts", connection);
        jdbcTemplate.update("UPDATE provider_connections SET status = 'DISCONNECTED', update_waiting = FALSE, "
                        + "provider_reference = NULL, busy_until = NULL, ended_at = CURRENT_TIMESTAMP(6) WHERE " + OWNED,
                bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id()));
    }

    /** Lets one update run at a time. A server that stopped halfway does not block the next one for long. */
    public boolean claim(ProviderConnection connection) {
        return jdbcTemplate.update("UPDATE provider_connections SET update_waiting = FALSE, "
                        + "busy_until = CURRENT_TIMESTAMP(6) + INTERVAL " + BUSY_MINUTES + " MINUTE WHERE " + OWNED
                        + " AND status = 'ACTIVE' AND (busy_until IS NULL OR busy_until < CURRENT_TIMESTAMP(6))",
                bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id())) == 1;
    }

    /** @param error why the update stopped, or null when it finished */
    public void release(ProviderConnection connection, String error) {
        jdbcTemplate.update("UPDATE provider_connections SET busy_until = NULL, last_error = ?, "
                        + "last_synced_at = IF(? IS NULL, CURRENT_TIMESTAMP(6), last_synced_at) WHERE " + OWNED
                        + " AND status <> 'DISCONNECTED'",
                error, error, bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id()));
    }

    public List<LinkedAccount> findAccounts(ProviderConnection connection) {
        return jdbcTemplate.query("SELECT linked_accounts.*, UNIX_TIMESTAMP(balance_as_of) AS balance_seconds "
                        + "FROM linked_accounts WHERE tenant_id = ? AND connection_id = ? ORDER BY name, id",
                (rs, rowNum) -> account(rs), bytes(connection.tenantId()), bytes(connection.id()));
    }

    public void addAccount(ProviderConnection connection, LinkedAccount account) {
        jdbcTemplate.update("INSERT INTO linked_accounts (id, tenant_id, connection_id, sealed_provider_id, name, "
                        + "account_type, account_number_last4, currency) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(account.id()), bytes(connection.tenantId()), bytes(connection.id()), account.sealedProviderId(),
                account.name(), account.type().name(), account.accountNumberLast4(), account.currency());
    }

    public void choose(ProviderConnection connection, Set<UUID> accountIds) {
        findAccounts(connection).forEach(account ->
                jdbcTemplate.update("UPDATE linked_accounts SET chosen = ? WHERE tenant_id = ? AND id = ?",
                        accountIds.contains(account.id()), bytes(connection.tenantId()), bytes(account.id())));
    }

    public void saveAccount(ProviderConnection connection, LinkedAccount account) {
        jdbcTemplate.update("UPDATE linked_accounts SET financial_account_id = ?, reported_balance = ?, "
                        + "available_balance = ?, balance_as_of = FROM_UNIXTIME(?), synced_through = ?, sealed_position = ? "
                        + "WHERE tenant_id = ? AND id = ?",
                account.financialAccountId() == null ? null : bytes(account.financialAccountId()),
                account.reportedBalance(), account.availableBalance(),
                account.balanceAsOf() == null ? null : seconds(account.balanceAsOf()), account.syncedThrough(),
                account.sealedPosition(), bytes(connection.tenantId()), bytes(account.id()));
    }

    /** False when this notification was handled before. */
    public boolean recordNotification(String providerCode, byte[] eventHash) {
        return jdbcTemplate.update("INSERT IGNORE INTO provider_webhook_events (provider_code, event_hash) VALUES (?, ?)",
                providerCode, eventHash) == 1;
    }

    public void markUpdateWaiting(String providerCode, String providerReference) {
        jdbcTemplate.query(SELECT + "WHERE link.provider_code = ? AND link.provider_reference = ? "
                                + "AND link.status = 'ACTIVE'",
                        (rs, rowNum) -> connection(rs), providerCode, providerReference)
                .forEach(connection -> {
                    jdbcTemplate.update("UPDATE provider_connections SET update_waiting = TRUE WHERE " + OWNED
                                    + " AND status = 'ACTIVE'",
                            bytes(connection.tenantId()), bytes(connection.userId()), bytes(connection.id()));
                    recordEvent(connection, "NOTIFIED", Map.of());
                });
    }

    /** {@code details} must never hold a token, an account number, a balance or a transaction. */
    public void recordEvent(ProviderConnection connection, String type, Map<String, ?> details) {
        try {
            jdbcTemplate.update("INSERT INTO provider_connection_events (id, tenant_id, connection_id, event_type, "
                            + "details) VALUES (?, ?, ?, ?, ?)",
                    bytes(UUID.randomUUID()), bytes(connection.tenantId()), bytes(connection.id()), type,
                    JSON.writeValueAsString(details));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public void deleteOldRecords() {
        jdbcTemplate.update("DELETE FROM provider_authorization_attempts WHERE expires_at < CURRENT_TIMESTAMP(6)");
        // Far longer than a notification is accepted for, so an old one cannot come back.
        jdbcTemplate.update("DELETE FROM provider_webhook_events WHERE received_at < CURRENT_TIMESTAMP(6) - INTERVAL 30 DAY");
    }

    private void deleteFrom(String table, ProviderConnection connection) {
        jdbcTemplate.update("DELETE FROM " + table + " WHERE tenant_id = ? AND connection_id = ?",
                bytes(connection.tenantId()), bytes(connection.id()));
    }

    private static ProviderConnection connection(ResultSet rs) throws SQLException {
        return new ProviderConnection(
                uuid(rs.getBytes("id")),
                uuid(rs.getBytes("tenant_id")),
                uuid(rs.getBytes("user_id")),
                uuid(rs.getBytes("consent_id")),
                rs.getString("provider_code"),
                rs.getString("country_code"),
                rs.getString("institution_code"),
                rs.getString("institution_name"),
                ConnectionStatus.valueOf(rs.getString("status")),
                rs.getString("provider_reference"),
                rs.getBoolean("update_waiting"),
                instant(rs.getBigDecimal("synced_seconds")),
                rs.getString("last_error"));
    }

    private static LinkedAccount account(ResultSet rs) throws SQLException {
        byte[] financialAccountId = rs.getBytes("financial_account_id");
        return new LinkedAccount(
                uuid(rs.getBytes("id")),
                rs.getString("sealed_provider_id"),
                rs.getString("name"),
                AccountType.valueOf(rs.getString("account_type")),
                rs.getString("account_number_last4"),
                rs.getString("currency"),
                rs.getBoolean("chosen"),
                financialAccountId == null ? null : uuid(financialAccountId),
                rs.getBigDecimal("reported_balance"),
                rs.getBigDecimal("available_balance"),
                instant(rs.getBigDecimal("balance_seconds")),
                rs.getObject("synced_through", LocalDate.class),
                rs.getString("sealed_position"));
    }

    private static BigDecimal seconds(Instant instant) {
        return BigDecimal.valueOf(instant.getEpochSecond()).add(BigDecimal.valueOf(instant.getNano() / 1000, 6));
    }

    private static Instant instant(BigDecimal seconds) {
        return seconds == null ? null
                : Instant.ofEpochSecond(seconds.longValue(), seconds.remainder(BigDecimal.ONE).movePointRight(9).longValue());
    }

    private static UUID uuid(byte[] value) {
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    public record Attempt(UUID connectionId, String sealedVerifier, boolean usable) {
    }
}
