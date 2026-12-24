package com.finwatch.account.application;

import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountType;
import com.finwatch.account.domain.FinancialAccount;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class FinancialAccountService {
    private final FinancialAccountRepository repository;
    private final FinancialAccountLedgerProvisioner ledgerProvisioner;

    public FinancialAccountService(
            FinancialAccountRepository repository,
            FinancialAccountLedgerProvisioner ledgerProvisioner) {
        this.repository = repository;
        this.ledgerProvisioner = ledgerProvisioner;
    }

    public FinancialAccount create(
            UUID tenantId,
            UUID actorId,
            String name,
            AccountType type,
            AccountClass accountClass,
            String providerName,
            String currency,
            BigDecimal currentBalance,
            boolean includeInTracking) {
        FinancialAccount account = new FinancialAccount(
                UUID.randomUUID(),
                tenantId,
                name.trim(),
                type,
                accountClass == null ? AccountClass.ASSET : accountClass,
                normalizeOptional(providerName),
                currency,
                currentBalance,
                AccountStatus.ACTIVE,
                includeInTracking,
                LocalDateTime.now(ZoneOffset.UTC),
                LocalDateTime.now(ZoneOffset.UTC));
        FinancialAccount created = repository.create(account);
        ledgerProvisioner.provisionOpeningBalance(created, actorId);
        return created;
    }

    @Transactional(readOnly = true)
    public List<FinancialAccount> list(UUID tenantId, boolean includeArchived) {
        return repository.findAllByTenantId(tenantId, includeArchived);
    }

    @Transactional(readOnly = true)
    public FinancialAccount get(UUID tenantId, UUID accountId) {
        return findOwned(tenantId, accountId);
    }

    public FinancialAccount updateDetails(
            UUID tenantId,
            UUID accountId,
            String name,
            AccountType type,
            AccountClass accountClass,
            String providerName,
            String currency) {
        FinancialAccount current = findOwned(tenantId, accountId);
        AccountClass resultingClass = accountClass == null ? current.accountClass() : accountClass;
        if ((!current.currency().equals(currency) || current.accountClass() != resultingClass)
                && ledgerProvisioner.hasPostedEntries(tenantId, accountId)) {
            throw new ConflictException(
                    "Currency and account class cannot change after ledger entries have been posted");
        }
        FinancialAccount updated;
        try {
            updated = current.updateDetails(
                    name.trim(), type, resultingClass, normalizeOptional(providerName), currency);
        } catch (IllegalStateException exception) {
            throw new ConflictException(exception.getMessage());
        }
        return saveOwned(updated);
    }

    public FinancialAccount changeStatus(UUID tenantId, UUID accountId, AccountStatus status) {
        FinancialAccount current = findOwned(tenantId, accountId);
        FinancialAccount updated;
        try {
            updated = current.changeStatus(status);
        } catch (IllegalArgumentException exception) {
            throw new InvalidOperationException(exception.getMessage());
        } catch (IllegalStateException exception) {
            throw new ConflictException(exception.getMessage());
        }
        return saveOwned(updated);
    }

    public FinancialAccount changeTracking(UUID tenantId, UUID accountId, boolean included) {
        FinancialAccount current = findOwned(tenantId, accountId);
        FinancialAccount updated;
        try {
            updated = current.changeTracking(included);
        } catch (IllegalStateException exception) {
            throw new ConflictException(exception.getMessage());
        }
        return saveOwned(updated);
    }

    public void archive(UUID tenantId, UUID accountId) {
        FinancialAccount current = findOwned(tenantId, accountId);
        FinancialAccount archived;
        try {
            archived = current.archive();
        } catch (IllegalStateException exception) {
            throw new ConflictException(exception.getMessage());
        }
        saveOwned(archived);
    }

    private FinancialAccount findOwned(UUID tenantId, UUID accountId) {
        return repository.findByIdAndTenantId(accountId, tenantId)
                .orElseThrow(AccountNotFoundException::new);
    }

    private FinancialAccount saveOwned(FinancialAccount account) {
        return repository.update(account).orElseThrow(AccountNotFoundException::new);
    }

    private static String normalizeOptional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    public static final class AccountNotFoundException extends RuntimeException {
        public AccountNotFoundException() {
            super("Financial account not found");
        }
    }

    public static final class ConflictException extends RuntimeException {
        public ConflictException(String message) {
            super(message);
        }
    }

    public static final class InvalidOperationException extends RuntimeException {
        public InvalidOperationException(String message) {
            super(message);
        }
    }
}
