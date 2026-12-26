package com.finwatch.connection.api;

import com.finwatch.account.domain.AccountType;
import com.finwatch.connection.application.ConnectionService;
import com.finwatch.connection.application.ConnectionService.ConnectionDetails;
import com.finwatch.connection.application.ConnectionService.OfferedInstitution;
import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.consent.domain.ConsentStatus;
import com.finwatch.country.application.Country.InstitutionKind;
import com.finwatch.country.application.Country.IntegrationStatus;
import com.finwatch.identity.application.FinwatchUserPrincipal;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** People see and change only their own connections. Tokens never appear in an answer. */
@RestController
@RequestMapping("/api/v1")
class ConnectionController {
    private static final int MAX_NOTIFICATION_BYTES = 64_000;

    private final ConnectionService connections;

    ConnectionController(ConnectionService connections) {
        this.connections = connections;
    }

    @GetMapping("/connections/institutions")
    List<InstitutionResponse> institutions(@AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return connections.institutions(principal).stream().map(InstitutionResponse::from).toList();
    }

    @GetMapping("/connections")
    List<ConnectionResponse> list(@AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return connections.list(principal).stream().map(ConnectionResponse::from).toList();
    }

    @PostMapping("/connections")
    @ResponseStatus(HttpStatus.CREATED)
    StartResponse start(
            @AuthenticationPrincipal FinwatchUserPrincipal principal, @Valid @RequestBody StartRequest request) {
        return new StartResponse(connections.start(
                principal, request.institutionCode(), request.scopes(), request.policyVersion()));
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
        return ConnectionResponse.from(connections.choose(principal, id, request.accountIds()));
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

    record StartRequest(
            @NotBlank @Size(max = 80) String institutionCode,
            @NotEmpty Set<@NotNull ConsentScope> scopes,
            @NotBlank @Size(max = 32) String policyVersion) {
    }

    record StartResponse(URI authorizationPage) {
    }

    /** @param code null when the person did not approve */
    record FinishRequest(
            @NotBlank @Size(max = 200) String state, @Size(max = 4000) String code, @Size(max = 500) String issuer) {
        @Override
        public String toString() {
            return "FinishRequest[hidden]";
        }
    }

    record ChooseRequest(@NotNull @Size(max = 100) Set<@NotNull UUID> accountIds) {
    }

    record InstitutionResponse(
            String code, String name, InstitutionKind kind, IntegrationStatus status, List<ConsentScope> scopes) {
        private static InstitutionResponse from(OfferedInstitution offered) {
            return new InstitutionResponse(
                    offered.institution().code(),
                    offered.institution().name(),
                    offered.institution().kind(),
                    offered.status(),
                    offered.scopes().stream().sorted().toList());
        }
    }

    record ConnectionResponse(
            UUID id,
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
                    details.connection().institutionCode(),
                    details.connection().institutionName(),
                    ended ? ConnectionStatus.NEEDS_RECONNECTING : details.connection().status(),
                    details.consent().scopes().stream().sorted().toList(),
                    details.consent().expiresAt(),
                    details.connection().updateWaiting(),
                    details.connection().lastSyncedAt(),
                    details.connection().lastError(),
                    details.accounts().stream().map(LinkedAccountResponse::from).toList());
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
            Instant balanceAsOf) {
        private static LinkedAccountResponse from(LinkedAccount account) {
            return new LinkedAccountResponse(
                    account.id(), account.name(), account.type(), account.accountNumberLast4(), account.currency(),
                    account.chosen(), account.financialAccountId(), plain(account.reportedBalance()),
                    plain(account.availableBalance()), account.balanceAsOf());
        }

        private static String plain(BigDecimal amount) {
            return amount == null ? null : amount.stripTrailingZeros().toPlainString();
        }
    }
}
