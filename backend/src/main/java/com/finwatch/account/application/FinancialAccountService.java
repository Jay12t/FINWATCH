package com.finwatch.account.application;

import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountType;
import com.finwatch.account.domain.FinancialAccount;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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
            String accountNumberLast4,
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
                normalizeOptional(accountNumberLast4),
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
            String accountNumberLast4,
            String currency) {
        FinancialAccount current = lockOwned(tenantId, accountId);
        AccountClass resultingClass = accountClass == null ? current.accountClass() : accountClass;
        if ((!current.currency().equals(currency) || current.accountClass() != resultingClass)
                && ledgerProvisioner.hasPostedEntries(tenantId, accountId)) {
            throw new ConflictException(
                    "Currency and account class cannot change after ledger entries have been posted");
        }
        FinancialAccount updated;
        try {
            updated = current.updateDetails(
                    name.trim(), type, resultingClass, normalizeOptional(providerName),
                    normalizeOptional(accountNumberLast4), currency);
        } catch (IllegalStateException exception) {
            throw new ConflictException(exception.getMessage());
        }
        return saveOwned(updated);
    }

    public FinancialAccount changeStatus(UUID tenantId, UUID accountId, AccountStatus status) {
        FinancialAccount current = lockOwned(tenantId, accountId);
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
        FinancialAccount current = lockOwned(tenantId, accountId);
        FinancialAccount updated;
        try {
            updated = current.changeTracking(included);
        } catch (IllegalStateException exception) {
            throw new ConflictException(exception.getMessage());
        }
        return saveOwned(updated);
    }

    public void archive(UUID tenantId, UUID accountId) {
        saveOwned(lockOwned(tenantId, accountId).archive());
    }

    public FinancialAccount restore(UUID tenantId, UUID accountId) {
        FinancialAccount current = lockOwned(tenantId, accountId);
        try {
            return saveOwned(current.restore());
        } catch (IllegalStateException exception) {
            throw new ConflictException(exception.getMessage());
        }
    }

    /** Locks an owned account so that a ledger posting can safely change its balance. */
    @Transactional(propagation = Propagation.MANDATORY)
    public FinancialAccount lockForPosting(UUID tenantId, UUID accountId) {
        return lockOwned(tenantId, accountId);
    }

    /** Applies a posted journal's effect to the stored balance, in the same database transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyBalanceChange(UUID tenantId, UUID accountId, BigDecimal change) {
        repository.updateBalance(lockOwned(tenantId, accountId).changeBalance(change));
    }

    /** Applies a reversal's effect. Unlike other postings, it may reach a removed account. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyReversal(UUID tenantId, UUID accountId, BigDecimal change) {
        repository.updateBalance(lockOwned(tenantId, accountId).undoBalanceChange(change));
    }

    private FinancialAccount lockOwned(UUID tenantId, UUID accountId) {
        return repository.findByIdAndTenantIdForUpdate(accountId, tenantId)
                .orElseThrow(AccountNotFoundException::new);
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
