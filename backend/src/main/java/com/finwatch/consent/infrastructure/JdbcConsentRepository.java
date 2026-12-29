package com.finwatch.consent.infrastructure;

import com.finwatch.consent.application.ConsentRepository;
import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.consent.domain.ConsentStatus;
import com.finwatch.country.application.InstitutionRef;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;

@Repository
class JdbcConsentRepository implements ConsentRepository {
    private static final String NOT_EXPIRED = "consent.expires_at > CURRENT_TIMESTAMP(6)";
    private static final String SELECT =
            "SELECT consent.*, IF(consent.status = 'ACTIVE' AND NOT " + NOT_EXPIRED + ", 'EXPIRED', consent.status) "
                    + "AS current_status, (SELECT GROUP_CONCAT(scope) FROM consent_scopes "
                    + "WHERE tenant_id = consent.tenant_id AND consent_id = consent.id) AS scopes "
                    + "FROM consents consent WHERE consent.tenant_id = ? AND consent.user_id = ?";
    private static final String ONE_PURPOSE =
            " consent.tenant_id = ? AND consent.user_id = ? AND consent.provider_code = ? "
                    + "AND consent.institution_country <=> ? AND consent.institution_code <=> ? AND consent.purpose = ? "
                    + "AND consent.status = 'ACTIVE'";

    private final JdbcTemplate jdbcTemplate;

    JdbcConsentRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public boolean lockMembership(UUID tenantId, UUID userId) {
        return !jdbcTemplate.queryForList(
                "SELECT 1 FROM tenant_memberships WHERE tenant_id = ? AND user_id = ? AND status = 'ACTIVE' FOR UPDATE",
                bytes(tenantId), bytes(userId)).isEmpty();
    }

    @Override
    public void closeExpired(
            UUID tenantId, UUID userId, String providerCode, InstitutionRef institution, ConsentPurpose purpose) {
        jdbcTemplate.query(
                        "SELECT consent.id FROM consents consent WHERE" + ONE_PURPOSE + " AND NOT " + NOT_EXPIRED,
                        (rs, rowNum) -> uuid(rs.getBytes("id")),
                        bytes(tenantId), bytes(userId), providerCode, country(institution), code(institution),
                        purpose.name())
                .forEach(id -> {
                    int closed = jdbcTemplate.update(
                            "UPDATE consents SET status = 'EXPIRED' WHERE tenant_id = ? AND id = ? AND status = 'ACTIVE'",
                            bytes(tenantId), bytes(id));
                    if (closed == 1) {
                        recordEvent(tenantId, userId, id, "EXPIRED");
                    }
                });
    }

    @Override
    public boolean hasActive(
            UUID tenantId, UUID userId, String providerCode, InstitutionRef institution, ConsentPurpose purpose) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM consents consent WHERE" + ONE_PURPOSE + ")",
                Boolean.class, bytes(tenantId), bytes(userId), providerCode, country(institution), code(institution),
                        purpose.name()));
    }

    @Override
    public UUID grant(
            UUID tenantId,
            UUID userId,
            String providerCode,
            InstitutionRef institution,
            ConsentPurpose purpose,
            Set<ConsentScope> scopes,
            String policyVersion) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO consents (id, tenant_id, user_id, provider_code, institution_country, institution_code, "
                        + "purpose, policy_version, granted_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP(6), "
                        + "CURRENT_TIMESTAMP(6) + INTERVAL ? DAY)",
                bytes(id), bytes(tenantId), bytes(userId), providerCode, country(institution), code(institution),
                        purpose.name(), policyVersion,
                purpose.lifetimeDays());
        for (ConsentScope scope : EnumSet.copyOf(scopes)) {
            jdbcTemplate.update("INSERT INTO consent_scopes (tenant_id, consent_id, scope) VALUES (?, ?, ?)",
                    bytes(tenantId), bytes(id), scope.name());
        }
        recordEvent(tenantId, userId, id, "GRANTED");
        return id;
    }

    @Override
    public boolean revoke(UUID tenantId, UUID userId, UUID consentId) {
        // One statement, so of two simultaneous requests only one can record the event.
        int revoked = jdbcTemplate.update(
                "UPDATE consents SET status = 'REVOKED', revoked_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE tenant_id = ? AND user_id = ? AND id = ? AND status = 'ACTIVE'",
                bytes(tenantId), bytes(userId), bytes(consentId));
        if (revoked == 1) {
            recordEvent(tenantId, userId, consentId, "REVOKED");
        }
        return revoked == 1;
    }

    @Override
    public Optional<Consent> find(UUID tenantId, UUID userId, UUID consentId) {
        return jdbcTemplate.query(SELECT + " AND consent.id = ?", (rs, rowNum) -> consent(rs),
                bytes(tenantId), bytes(userId), bytes(consentId)).stream().findFirst();
    }

    @Override
    public List<Consent> findAll(UUID tenantId, UUID userId, boolean activeOnly) {
        return jdbcTemplate.query(
                SELECT + (activeOnly ? " AND consent.status = 'ACTIVE' AND " + NOT_EXPIRED : "")
                        + " ORDER BY consent.granted_at DESC, consent.id",
                (rs, rowNum) -> consent(rs), bytes(tenantId), bytes(userId));
    }

    @Override
    public Optional<UUID> findAuthorizing(
            UUID tenantId,
            UUID userId,
            String providerCode,
            InstitutionRef institution,
            ConsentPurpose purpose,
            ConsentScope scope) {
        return jdbcTemplate.query(
                "SELECT consent.id FROM consents consent "
                        + "JOIN consent_scopes allowed ON allowed.tenant_id = consent.tenant_id "
                        + "AND allowed.consent_id = consent.id AND allowed.scope = ? "
                        + "JOIN tenants tenant ON tenant.id = consent.tenant_id AND tenant.status = 'ACTIVE' "
                        + "JOIN users person ON person.id = consent.user_id AND person.status = 'ACTIVE' "
                        + "JOIN tenant_memberships membership ON membership.tenant_id = consent.tenant_id "
                        + "AND membership.user_id = consent.user_id AND membership.status = 'ACTIVE' "
                        + "JOIN integration_providers provider ON provider.code = consent.provider_code "
                        + "AND provider.enabled = TRUE AND provider.stage = 'PRODUCTION' "
                        + "JOIN country_integration_providers offered ON offered.provider_code = provider.code "
                        + "AND offered.country_code = COALESCE(consent.institution_country, person.country_code) "
                        + "AND offered.enabled = TRUE "
                        + "LEFT JOIN provider_institutions route ON route.provider_code = provider.code "
                        + "AND route.country_code = consent.institution_country "
                        + "AND route.institution_code = consent.institution_code AND route.stage = 'PRODUCTION' "
                        + "WHERE" + ONE_PURPOSE + " AND " + NOT_EXPIRED
                        + " AND (consent.institution_code IS NULL OR route.provider_code IS NOT NULL)",
                (rs, rowNum) -> uuid(rs.getBytes("id")),
                scope.name(), bytes(tenantId), bytes(userId), providerCode, country(institution), code(institution),
                        purpose.name()).stream().findFirst();
    }

    /** Copies what was agreed into the event, so the history can be read without any other table. */
    private void recordEvent(UUID tenantId, UUID actorId, UUID consentId, String type) {
        jdbcTemplate.update(
                "INSERT INTO consent_events (id, tenant_id, consent_id, actor_id, event_type, details) "
                        + "SELECT ?, consent.tenant_id, consent.id, ?, ?, JSON_OBJECT("
                        + "'provider', consent.provider_code, 'institution', consent.institution_code, 'purpose', consent.purpose, "
                        + "'policyVersion', consent.policy_version, 'scopes', "
                        + "(SELECT JSON_ARRAYAGG(scope) FROM consent_scopes "
                        + "WHERE tenant_id = consent.tenant_id AND consent_id = consent.id)) "
                        + "FROM consents consent WHERE consent.tenant_id = ? AND consent.id = ?",
                bytes(UUID.randomUUID()), bytes(actorId), type, bytes(tenantId), bytes(consentId));
    }

    private static Consent consent(ResultSet rs) throws SQLException {
        return new Consent(
                uuid(rs.getBytes("id")),
                rs.getString("provider_code"),
                rs.getString("institution_code") == null ? null
                        : new InstitutionRef(rs.getString("institution_country"), rs.getString("institution_code")),
                ConsentPurpose.valueOf(rs.getString("purpose")),
                Arrays.stream(rs.getString("scopes").split(","))
                        .map(ConsentScope::valueOf)
                        .collect(Collectors.toCollection(() -> EnumSet.noneOf(ConsentScope.class))),
                rs.getString("policy_version"),
                ConsentStatus.valueOf(rs.getString("current_status")),
                rs.getObject("granted_at", LocalDateTime.class),
                rs.getObject("expires_at", LocalDateTime.class),
                rs.getObject("revoked_at", LocalDateTime.class));
    }

    private static String country(InstitutionRef institution) {
        return institution == null ? null : institution.countryCode();
    }

    private static String code(InstitutionRef institution) {
        return institution == null ? null : institution.code();
    }

    private static UUID uuid(byte[] value) {
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
