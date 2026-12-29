package com.finwatch.providers.application;

import com.finwatch.account.domain.AccountType;
import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.consent.domain.ConsentScope;
import org.springframework.http.HttpHeaders;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reads financial data that a person approved at their own institution. There is deliberately no way to
 * move money, and no way to pass in a password, PIN or one-time code.
 *
 * <p>Write one adapter for each provider, from that provider's own documentation. Anything the provider
 * does not supply is null, never a guess.
 */
public interface FinancialDataProvider extends IntegrationProvider {
    /** False until the adapter has the credentials it needs. */
    boolean ready();

    /** What this provider can supply. FINWATCH asks for nothing else. */
    Set<ConsentScope> scopes();

    Capabilities capabilities();

    /** What the person's browser needs to let them sign in and approve. */
    ApprovalStart startAuthorization(AuthorizedAccess access, AuthorizationRequest request);

    ProviderGrant completeAuthorization(AuthorizedAccess access, AuthorizationAnswer answer);

    /** A provider whose access is not renewed keeps this, so the person is asked to approve again. */
    default ProviderGrant refresh(AuthorizedAccess access, ProviderGrant grant) {
        throw new ProviderException(
                ProviderException.Problem.AUTHORIZATION_ENDED, "This provider does not renew its permissions");
    }

    /** Needs no consent, because it is used when the consent has ended. */
    void revoke(ProviderGrant grant);

    List<ProviderAccount> accounts(AuthorizedAccess access, ProviderGrant grant);

    ProviderBalance balance(AuthorizedAccess access, ProviderGrant grant, String providerAccountId);

    /**
     * @param cursor null for the first page, except that an incremental provider first gets the position that
     *        its last answer gave
     */
    TransactionPage transactions(
            AuthorizedAccess access, ProviderGrant grant, String providerAccountId, LocalDate from, String cursor);

    /** The notification, if it is genuine and recent. Empty also when the provider sends none. */
    default Optional<ProviderNotification> verifyNotification(HttpHeaders headers, byte[] body) {
        return Optional.empty();
    }

    /**
     * @param historyDays how far back the provider can read
     * @param incremental true when it continues from a saved position and names the lines it withdrew. False when
     *        it returns every line of the period, so that a missing one has been withdrawn
     */
    record Capabilities(int historyDays, boolean incremental) {
    }

    sealed interface ApprovalStart {
    }

    /** A page on the institution's or provider's own site. */
    record ApprovalPage(URI page) implements ApprovalStart {
    }

    /**
     * Settings for the provider's own window, for a provider that opens the institution's page from there.
     *
     * @param settings reach the browser, so they must never hold a secret
     */
    record ApprovalWindow(Map<String, String> settings) implements ApprovalStart {
    }

    /**
     * @param institutionReference the provider's name for the chosen institution, or null
     * @param state must come back unchanged
     * @param codeChallenge PKCE, S256
     */
    record AuthorizationRequest(
            String institutionReference, Set<ConsentScope> scopes, URI returnTo, String state, String codeChallenge) {
    }

    /**
     * @param code the one-time code or reference that the approval produced
     * @param issuer who says it answered, or null
     */
    record AuthorizationAnswer(String code, String issuer, URI returnTo, String codeVerifier) {
        @Override
        public String toString() {
            return "AuthorizationAnswer[hidden]";
        }
    }

    /**
     * @param type BANK, SAVINGS or MOBILE_MONEY. Leave out loans and cards
     * @param accountNumber whole or masked, or null. Only the last four digits are kept
     */
    record ProviderAccount(
            String providerAccountId, String name, AccountType type, String accountNumber, String currency) {
        @Override
        public String toString() {
            return "ProviderAccount[hidden]";
        }
    }

    record ProviderBalance(BigDecimal current, BigDecimal available, String currency, Instant asOf) {
    }

    /**
     * Money out is negative.
     *
     * @param providerTransactionId null when the provider gives none
     * @param pending not final yet, so FINWATCH waits for it
     */
    record ProviderTransaction(
            String providerTransactionId,
            BigDecimal amount,
            String currency,
            LocalDate occurredOn,
            String description,
            String reference,
            boolean pending) {
    }

    /**
     * @param removed IDs of lines the provider withdrew. Always empty unless it is incremental
     * @param nextCursor null on the last page
     * @param position where to continue next time. Only on the last page of an incremental provider
     */
    record TransactionPage(
            List<ProviderTransaction> transactions, List<String> removed, String nextCursor, String position) {
        public TransactionPage(List<ProviderTransaction> transactions, String nextCursor) {
            this(transactions, List.of(), nextCursor, null);
        }
    }

    /** @param grantReference matches {@link ProviderGrant#reference()} */
    record ProviderNotification(String id, String grantReference) {
    }
}
