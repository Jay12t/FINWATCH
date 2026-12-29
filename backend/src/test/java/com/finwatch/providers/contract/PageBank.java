package com.finwatch.providers.contract;

import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderGrant;
import org.springframework.http.HttpHeaders;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Works like OAuth: the bank's page, a code, tokens that end, and every line of a period on numbered pages. */
public class PageBank extends TestProvider {
    private final Set<String> tokens = new HashSet<>();

    @Override
    public String code() {
        return "pagebank";
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(365, false);
    }

    @Override
    public ApprovalStart startAuthorization(AuthorizedAccess access, AuthorizationRequest request) {
        return new ApprovalPage(URI.create("https://page.test/approve?state=" + request.state()));
    }

    @Override
    public ProviderGrant completeAuthorization(AuthorizedAccess access, AuthorizationAnswer answer) {
        called("authorize");
        if (!"code".equals(answer.code())) {
            throw new ProviderException(Problem.REFUSED, "Unknown code");
        }
        return grant(UUID.randomUUID().toString());
    }

    @Override
    public ProviderGrant refresh(AuthorizedAccess access, ProviderGrant grant) {
        called("refresh");
        return grant(grant.reference());
    }

    private ProviderGrant grant(String reference) {
        String token = "access-" + UUID.randomUUID();
        tokens.add(token);
        return new ProviderGrant(token, "refresh-" + UUID.randomUUID(), Instant.now().plusSeconds(3600), reference);
    }

    @Override
    public void revoke(ProviderGrant grant) {
        called("revoke");
        tokens.remove(grant.accessToken());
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
        return new ProviderBalance(account(providerAccountId).balance, null, "GHS", null);
    }

    @Override
    public TransactionPage transactions(
            AuthorizedAccess access, ProviderGrant grant, String providerAccountId, LocalDate from, String cursor) {
        read("transactions", grant);
        List<ProviderTransaction> known = account(providerAccountId).current().stream()
                .filter(line -> !line.day().isBefore(from))
                .map(line -> new ProviderTransaction(
                        line.id(), line.amount(), "GHS", line.day(), line.text(), line.reference(), line.pending()))
                .toList();
        int page = cursor == null ? 0 : Integer.parseInt(cursor);
        return new TransactionPage(known.stream().skip(page).limit(1).toList(),
                page + 1 < known.size() ? String.valueOf(page + 1) : null);
    }

    @Override
    public Optional<ProviderNotification> verifyNotification(HttpHeaders headers, byte[] body) {
        return "genuine".equals(headers.getFirst("X-Test-Signature"))
                ? Optional.of(new ProviderNotification("n1", new String(body))) : Optional.empty();
    }

    private void read(String operation, ProviderGrant grant) {
        called(operation);
        if (!tokens.contains(grant.accessToken())) {
            throw new ProviderException(Problem.AUTHORIZATION_ENDED, "Unknown token");
        }
    }
}
