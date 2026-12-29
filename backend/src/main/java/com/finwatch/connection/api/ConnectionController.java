package com.finwatch.connection.api;

import com.finwatch.account.domain.AccountType;
import com.finwatch.connection.application.ConnectionService;
import com.finwatch.connection.application.ConnectionService.ConnectionDetails;
import com.finwatch.connection.application.ConnectionService.OfferedInstitution;
import com.finwatch.connection.application.Reconciliation;
import com.finwatch.connection.application.Reconciliation.Agreement;
import com.finwatch.connection.application.Reconciliation.Comparison;
import com.finwatch.connection.application.Reconciliation.Decision;
import com.finwatch.connection.application.Reconciliation.Review;
import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.ExternalLine;
import com.finwatch.connection.domain.ExternalLine.ReviewReason;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.consent.domain.ConsentStatus;
import com.finwatch.country.application.Country.InstitutionKind;
import com.finwatch.country.application.Country.IntegrationStatus;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.TransactionView;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.providers.application.FinancialDataProvider.ApprovalPage;
import com.finwatch.providers.application.FinancialDataProvider.ApprovalWindow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** People see and change only their own connections. Tokens never appear in an answer. */
@RestController
@RequestMapping("/api/v1")
class ConnectionController {
    private static final int MAX_NOTIFICATION_BYTES = 64_000;

    private final ConnectionService connections;
    private final Reconciliation reconciliation;

    ConnectionController(ConnectionService connections, Reconciliation reconciliation) {
        this.connections = connections;
        this.reconciliation = reconciliation;
    }

    @GetMapping("/connections/institutions")
    List<InstitutionResponse> institutions(
            @AuthenticationPrincipal FinwatchUserPrincipal principal, @RequestParam(required = false) String country) {
        return connections.institutions(principal, country).stream().map(InstitutionResponse::from).toList();
    }

    @GetMapping("/connections/countries")
    List<CountryResponse> countries() {
        return connections.countries().stream().map(offered -> new CountryResponse(offered.country().code(),
                offered.country().name(), offered.institutions(), offered.connectable())).toList();
    }

    /** Lines that count nowhere until the person decides. */
    @GetMapping("/connections/review")
    List<ReviewResponse> reviews(@AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return reconciliation.reviews(principal).stream().map(ReviewResponse::from).toList();
    }

    @PostMapping("/connections/review/{lineId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @PathVariable UUID lineId,
            @Valid @RequestBody DecisionRequest request) {
        reconciliation.decide(principal, lineId, request.decision());
    }

    @GetMapping("/connections")
    List<ConnectionResponse> list(@AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return connections.list(principal).stream().map(ConnectionResponse::from).toList();
    }

    @PostMapping("/connections")
    @ResponseStatus(HttpStatus.CREATED)
    StartResponse start(
            @AuthenticationPrincipal FinwatchUserPrincipal principal, @Valid @RequestBody StartRequest request) {
        return switch (connections.start(principal, request.countryCode(), request.institutionCode(), request.scopes(),
                request.policyVersion())) {
            case ApprovalPage(URI page) -> new StartResponse(page, null);
            case ApprovalWindow(Map<String, String> settings) -> new StartResponse(null, settings);
        };
    }

    /** The answer the institution sent back through the person's browser. */
    @PostMapping("/connections/authorization")
    ConnectionResponse finish(
            @AuthenticationPrincipal FinwatchUserPrincipal principal, @Valid @RequestBody FinishRequest request) {
        return ConnectionResponse.from(
                connections.finish(principal, request.state(), request.code(), request.issuer()));
    }

    @PutMapping("/connections/{id}/accounts")
    ConnectionResponse choose(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody ChooseRequest request) {
        return ConnectionResponse.from(connections.choose(principal, id, request.accountIds(),
                request.joinTo() == null ? Map.of() : request.joinTo()));
    }

    @PostMapping("/connections/{id}/update")
    ConnectionResponse update(@AuthenticationPrincipal FinwatchUserPrincipal principal, @PathVariable UUID id) {
        return ConnectionResponse.from(connections.update(principal, id));
    }

    @DeleteMapping("/connections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disconnect(@AuthenticationPrincipal FinwatchUserPrincipal principal, @PathVariable UUID id) {
        connections.disconnect(principal, id);
    }

    /** Called by a provider, not by a person. It only marks a connection as having something new. */
    @PostMapping("/provider-notifications/{providerCode}")
    ResponseEntity<Void> notification(
            @PathVariable String providerCode, @RequestHeader HttpHeaders headers, HttpServletRequest request)
            throws IOException {
        // The signature covers the exact bytes, so the body is read before anything parses it.
        byte[] body = request.getInputStream().readNBytes(MAX_NOTIFICATION_BYTES + 1);
        boolean genuine = body.length <= MAX_NOTIFICATION_BYTES && connections.notified(providerCode, headers, body);
        return ResponseEntity.status(genuine ? HttpStatus.NO_CONTENT : HttpStatus.UNAUTHORIZED).build();
    }

    /** @param countryCode null for the person's own country */
    record StartRequest(
            @Size(min = 2, max = 2) String countryCode,
            @NotBlank @Size(max = 80) String institutionCode,
            @NotEmpty Set<@NotNull ConsentScope> scopes,
            @NotBlank @Size(max = 32) String policyVersion) {
    }

    /** One of the two. The window settings never hold a secret. */
    record StartResponse(URI authorizationPage, Map<String, String> window) {
    }

    /** @param code null when the person did not approve */
    record FinishRequest(
            @NotBlank @Size(max = 200) String state, @Size(max = 4000) String code, @Size(max = 500) String issuer) {
        @Override
        public String toString() {
            return "FinishRequest[hidden]";
        }
    }

    /** @param joinTo from a chosen account to the FINWATCH account that already stands for it, or null */
    record ChooseRequest(
            @NotNull @Size(max = 100) Set<@NotNull UUID> accountIds,
            @Size(max = 100) Map<@NotNull UUID, @NotNull UUID> joinTo) {
    }

    record DecisionRequest(@NotNull Decision decision) {
    }

    record CountryResponse(String code, String name, int institutions, int connectable) {
    }

    /**
     * Amounts are signed decimal strings. Money out is negative.
     *
     * @param otherLine the line it may belong with, or null
     * @param record what is or may be the same in the person's records, or null
     */
    record ReviewResponse(
            UUID id,
            ReviewReason reason,
            UUID accountId,
            String amount,
            String currency,
            LocalDate occurredOn,
            String description,
            OtherResponse otherLine,
            OtherResponse record) {
        private static ReviewResponse from(Review review) {
            ExternalLine line = review.line();
            ExternalLine other = review.otherLine();
            TransactionView record = review.record();
            return new ReviewResponse(line.id(), line.reviewReason(), line.accountId(),
                    LinkedAccountResponse.plain(line.amount()), line.currency(), line.occurredOn(), line.description(),
                    other == null ? null : new OtherResponse(other.id(), other.accountId(),
                            LinkedAccountResponse.plain(other.amount()), other.occurredOn(), other.description()),
                    record == null ? null : new OtherResponse(record.id(), record.accountId(),
                            LinkedAccountResponse.plain(record.accountSide() == EntrySide.DEBIT
                                    ? record.amount() : record.amount().negate()),
                            record.occurredOn(), record.description()));
        }
    }

    /** @param id of the line or of the record */
    record OtherResponse(UUID id, UUID accountId, String amount, LocalDate occurredOn, String description) {
    }

    record InstitutionResponse(
            String code, String name, InstitutionKind kind, IntegrationStatus status, List<ConsentScope> scopes,
            String providerName) {
        private static InstitutionResponse from(OfferedInstitution offered) {
            return new InstitutionResponse(
                    offered.institution().code(),
                    offered.institution().name(),
                    offered.institution().kind(),
                    offered.status(),
                    offered.scopes().stream().sorted().toList(),
                    offered.providerName());
        }
    }

    record ConnectionResponse(
            UUID id,
            String countryCode,
            String institutionCode,
            String institutionName,
            ConnectionStatus status,
            List<ConsentScope> scopes,
            LocalDateTime permissionEndsAt,
            boolean updateWaiting,
            Instant lastSyncedAt,
            String lastError,
            List<LinkedAccountResponse> accounts) {
        private static ConnectionResponse from(ConnectionDetails details) {
            boolean ended = details.consent().status() != ConsentStatus.ACTIVE;
            return new ConnectionResponse(
                    details.connection().id(),
                    details.connection().countryCode(),
                    details.connection().institutionCode(),
                    details.connection().institutionName(),
                    ended ? ConnectionStatus.NEEDS_RECONNECTING : details.connection().status(),
                    details.consent().scopes().stream().sorted().toList(),
                    details.consent().expiresAt(),
                    details.connection().updateWaiting(),
                    details.connection().lastSyncedAt(),
                    details.connection().lastError(),
                    details.accounts().stream()
                            .map(account -> LinkedAccountResponse.from(account, details.comparisons().get(account.id())))
                            .toList());
        }
    }

    /** Amounts are decimal strings so JavaScript clients do not lose precision. */
    record LinkedAccountResponse(
            UUID id,
            String name,
            AccountType type,
            String accountNumberLast4,
            String currency,
            boolean chosen,
            UUID financialAccountId,
            String reportedBalance,
            String availableBalance,
            Instant balanceAsOf,
            String finwatchBalance,
            String setAside,
            String difference,
            Agreement reconciliation,
            int waitingForReview) {
        private static LinkedAccountResponse from(LinkedAccount account, Comparison comparison) {
            return new LinkedAccountResponse(
                    account.id(), account.name(), account.type(), account.accountNumberLast4(), account.currency(),
                    account.chosen(), account.financialAccountId(), plain(account.reportedBalance()),
                    plain(account.availableBalance()), account.balanceAsOf(),
                    comparison == null ? null : plain(comparison.finwatchBalance()),
                    comparison == null ? null : plain(comparison.setAside()),
                    comparison == null ? null : plain(comparison.difference()),
                    comparison == null ? null : comparison.agreement(),
                    comparison == null ? 0 : comparison.reviews());
        }

        private static String plain(BigDecimal amount) {
            return amount == null ? null : amount.stripTrailingZeros().toPlainString();
        }
    }
}
