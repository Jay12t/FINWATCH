package com.finwatch.identity.infrastructure;

import com.finwatch.identity.application.AccountDeletionService.Reason;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;

/**
 * Deletes one person's rows from every module's tables, children first. A new table that refers to
 * a tenant or user must be added here; the deletion test fails until it is.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class JdbcAccountEraser {
    private static final List<String> TENANT_ROWS = List.of(
            "DELETE FROM external_transactions WHERE tenant_id = ?",
            "DELETE FROM external_balances WHERE tenant_id = ?",
            "DELETE FROM ledger_audit_events WHERE tenant_id = ?",
            "DELETE FROM ledger_entries WHERE tenant_id = ?",
            // Reversals point at the transactions they reverse, so they go first.
            "DELETE FROM financial_transactions WHERE tenant_id = ? AND reversal_of_transaction_id IS NOT NULL",
            "DELETE FROM financial_transactions WHERE tenant_id = ?",
            "DELETE FROM ledger_accounts WHERE tenant_id = ?",
            "DELETE FROM savings_goals WHERE tenant_id = ?",
            "DELETE FROM transaction_categories WHERE tenant_id = ?",
            "DELETE FROM provider_connection_events WHERE tenant_id = ?",
            "DELETE FROM provider_connection_secrets WHERE tenant_id = ?",
            "DELETE FROM provider_authorization_attempts WHERE tenant_id = ?",
            "DELETE FROM linked_accounts WHERE tenant_id = ?",
            "DELETE FROM provider_connections WHERE tenant_id = ?",
            "DELETE FROM financial_accounts WHERE tenant_id = ?",
            "DELETE FROM investment_holdings WHERE tenant_id = ?",
            "DELETE FROM consent_events WHERE tenant_id = ?",
            "DELETE FROM consent_scopes WHERE tenant_id = ?",
            "DELETE FROM consents WHERE tenant_id = ?",
            "DELETE FROM identity_audit_events WHERE tenant_id = ?",
            "DELETE FROM tenant_memberships WHERE tenant_id = ?",
            "DELETE FROM tenants WHERE id = ?");
    private static final List<String> USER_ROWS = List.of(
            "DELETE FROM email_verification_tokens WHERE user_id = ?",
            "DELETE FROM email_verification_codes WHERE user_id = ?",
            "DELETE FROM password_reset_tokens WHERE user_id = ?",
            "DELETE FROM user_security_questions WHERE user_id = ?",
            "DELETE FROM passkeys WHERE user_id = ?",
            "DELETE FROM users WHERE id = ?");

    private final JdbcTemplate jdbcTemplate;

    JdbcAccountEraser(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean ownsPersonalTenantAlone(UUID tenantId, UUID userId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM tenants WHERE id = ? AND tenant_type = 'PERSONAL') "
                        + "AND NOT EXISTS (SELECT 1 FROM tenant_memberships WHERE tenant_id = ? AND user_id <> ?) "
                        + "AND NOT EXISTS (SELECT 1 FROM tenant_memberships WHERE user_id = ? AND tenant_id <> ?)",
                Boolean.class, bytes(tenantId), bytes(tenantId), bytes(userId), bytes(userId), bytes(tenantId)));
    }

    public void erase(UUID tenantId, UUID userId) {
        // Every posting locks its account first, so this waits for any that are still running.
        jdbcTemplate.queryForList("SELECT 1 FROM financial_accounts WHERE tenant_id = ? FOR UPDATE", bytes(tenantId));
        // Lifts the append-only guards for this tenant alone, on this connection alone.
        jdbcTemplate.update("SET @finwatch_erasing_tenant = ?", (Object) bytes(tenantId));
        try {
            TENANT_ROWS.forEach(sql -> jdbcTemplate.update(sql, (Object) bytes(tenantId)));
            USER_ROWS.forEach(sql -> jdbcTemplate.update(sql, (Object) bytes(userId)));
        } finally {
            jdbcTemplate.execute("SET @finwatch_erasing_tenant = NULL");
        }
    }

    public void saveSurvey(Reason reason, String comment) {
        jdbcTemplate.update(
                "INSERT INTO account_deletion_surveys (id, reason, comment, created_on) "
                        + "VALUES (?, ?, ?, CURRENT_DATE)",
                bytes(UUID.randomUUID()), reason.name(), comment);
    }
}
