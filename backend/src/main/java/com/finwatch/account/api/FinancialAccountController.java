package com.finwatch.account.api;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.AccountType;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/accounts")
public class FinancialAccountController {
    private final FinancialAccountService service;

    public FinancialAccountController(FinancialAccountService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<AccountResponse> create(
            @Valid @RequestBody CreateAccountRequest request,
            Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        FinancialAccount account = service.create(
                principal.tenantId(),
                principal.userId(),
                request.name(),
                request.type(),
                request.accountClass(),
                request.providerName(),
                request.accountNumberLast4(),
                request.currency(),
                request.currentBalance(),
                request.includeInTracking());
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.id()))
                .body(AccountResponse.from(account));
    }

    @GetMapping
    public List<AccountResponse> list(
            @RequestParam(defaultValue = "false") boolean includeArchived,
            Authentication authentication) {
        return service.list(tenantId(authentication), includeArchived).stream()
                .map(AccountResponse::from)
                .toList();
    }

    @GetMapping("/{accountId}")
    public AccountResponse get(@PathVariable UUID accountId, Authentication authentication) {
        return AccountResponse.from(service.get(tenantId(authentication), accountId));
    }

    @PutMapping("/{accountId}")
    public AccountResponse update(
            @PathVariable UUID accountId,
            @Valid @RequestBody UpdateAccountRequest request,
            Authentication authentication) {
        return AccountResponse.from(service.updateDetails(
                tenantId(authentication),
                accountId,
                request.name(),
                request.type(),
                request.accountClass(),
                request.providerName(),
                request.accountNumberLast4(),
                request.currency()));
    }

    @PatchMapping("/{accountId}/status")
    public AccountResponse changeStatus(
            @PathVariable UUID accountId,
            @Valid @RequestBody StatusRequest request,
            Authentication authentication) {
        return AccountResponse.from(service.changeStatus(
                tenantId(authentication), accountId, request.status()));
    }

    @PatchMapping("/{accountId}/tracking")
    public AccountResponse changeTracking(
            @PathVariable UUID accountId,
            @Valid @RequestBody TrackingRequest request,
            Authentication authentication) {
        return AccountResponse.from(service.changeTracking(
                tenantId(authentication), accountId, request.includeInTracking()));
    }

    @PostMapping("/{accountId}/restore")
    public AccountResponse restore(@PathVariable UUID accountId, Authentication authentication) {
        return AccountResponse.from(service.restore(tenantId(authentication), accountId));
    }

    @DeleteMapping("/{accountId}")
    public ResponseEntity<Void> archive(@PathVariable UUID accountId, Authentication authentication) {
        service.archive(tenantId(authentication), accountId);
        return ResponseEntity.noContent().build();
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(
            FinancialAccountService.AccountNotFoundException.class)
    public ResponseEntity<Void> accountNotFound() {
        return ResponseEntity.notFound().build();
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(
            FinancialAccountService.ConflictException.class)
    public ResponseEntity<Void> accountConflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(
            FinancialAccountService.InvalidOperationException.class)
    public ResponseEntity<Void> invalidOperation() {
        return ResponseEntity.badRequest().build();
    }

    private static UUID tenantId(Authentication authentication) {
        return principal(authentication).tenantId();
    }

    private static FinwatchUserPrincipal principal(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return principal;
    }

    public record CreateAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            AccountClass accountClass,
            @Size(max = 120) String providerName,
            @Pattern(regexp = "[0-9]{4}") String accountNumberLast4,
            @NotBlank @Pattern(regexp = "[A-Z0-9]{3,12}") String currency,
            @NotNull @Digits(integer = 16, fraction = 8) BigDecimal currentBalance,
            @NotNull Boolean includeInTracking) {
    }

    public record UpdateAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            AccountClass accountClass,
            @Size(max = 120) String providerName,
            @Pattern(regexp = "[0-9]{4}") String accountNumberLast4,
            @NotBlank @Pattern(regexp = "[A-Z0-9]{3,12}") String currency) {
    }

    public record StatusRequest(@NotNull AccountStatus status) {
    }

    public record TrackingRequest(@NotNull Boolean includeInTracking) {
    }

    public record AccountResponse(
            UUID id,
            String name,
            AccountType type,
            AccountClass accountClass,
            String providerName,
            String accountNumberLast4,
            String currency,
            BigDecimal currentBalance,
            AccountStatus status,
            boolean includeInTracking,
            java.time.LocalDateTime createdAt,
            java.time.LocalDateTime updatedAt) {
        private static AccountResponse from(FinancialAccount account) {
            return new AccountResponse(
                    account.id(),
                    account.name(),
                    account.type(),
                    account.accountClass(),
                    account.providerName(),
                    account.accountNumberLast4(),
                    account.currency(),
                    account.currentBalance(),
                    account.status(),
                    account.includeInTracking(),
                    account.createdAt(),
                    account.updatedAt());
        }
    }
}
