package com.finwatch.providers.contract;

import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderGrant;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Works differently in every way: a window, a permanent ID instead of tokens, amounts in pesewas, and only what
 * changed since a saved position, with the lines it withdrew.
 */
public class WindowBank extends TestProvider {
    private final Set<String> permanentIds = new HashSet<>();

    @Override
    public String code() {
        return "windowbank";
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(60, true);
    }

    @Override
    public ApprovalStart startAuthorization(AuthorizedAccess access, AuthorizationRequest request) {
        return new ApprovalWindow(Map.of("publicKey", "public", "state", request.state()));
    }

    @Override
    public ProviderGrant completeAuthorization(AuthorizedAccess access, AuthorizationAnswer answer) {
        called("authorize");
        if (!"code".equals(answer.code())) {
            throw new ProviderException(Problem.REFUSED, "Unknown reference");
        }
        String id = "permanent-" + UUID.randomUUID();
        permanentIds.add(id);
        return new ProviderGrant(id, null, null, null);
    }

    @Override
    public void revoke(ProviderGrant grant) {
        called("revoke");
        permanentIds.remove(grant.accessToken());
    }

    @Override
    public List<ProviderAccount> accounts(AuthorizedAccess access, ProviderGrant grant) {
        read("accounts", grant);
        return accounts.values().stream()
                .map(account -> new ProviderAccount(account.id, "Account " + account.id, account.type, account.number, "GHS"))
                .toList();
    }

    @Override
    public ProviderBalance balance(AuthorizedAccess access, ProviderGrant grant, String providerAccountId) {
        read("balance", grant);
        long pesewas = account(providerAccountId).balance.movePointRight(2).longValueExact();
        return new ProviderBalance(cedis(pesewas), null, "GHS", null);
    }

    @Override
    public TransactionPage transactions(
            AuthorizedAccess access, ProviderGrant grant, String providerAccountId, LocalDate from, String cursor) {
        read("transactions", grant);
        List<Change> all = account(providerAccountId).changes;
        int start = cursor == null ? 0 : Integer.parseInt(cursor);
        int end = Math.min(all.size(), start + 2);
        List<Change> changes = all.subList(start, end);
        String next = String.valueOf(end);
        return new TransactionPage(
                changes.stream().filter(change -> !change.removed() && !change.day().isBefore(from))
                        .map(change -> new ProviderTransaction(change.id(),
                                cedis(change.amount().movePointRight(2).longValueExact()), "GHS", change.day(),
                                change.text(), change.reference(), change.pending()))
                        .toList(),
                changes.stream().filter(Change::removed).map(Change::id).toList(),
                end < all.size() ? next : null, end < all.size() ? null : next);
    }

    private static BigDecimal cedis(long pesewas) {
        return BigDecimal.valueOf(pesewas, 2);
    }

    private void read(String operation, ProviderGrant grant) {
        called(operation);
        if (!permanentIds.contains(grant.accessToken())) {
            throw new ProviderException(Problem.AUTHORIZATION_ENDED, "Unknown ID");
        }
    }
}
