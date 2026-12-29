package com.finwatch.consent.api;

import com.finwatch.consent.application.ConsentService;
import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** People see and change only their own consents. The workspace always comes from the session. */
@RestController
@RequestMapping("/api/v1/consents")
class ConsentController {
    private final ConsentService consents;

    ConsentController(ConsentService consents) {
        this.consents = consents;
    }

    /** What can be agreed to, and the policy version that must be shown first. */
    @GetMapping("/purposes")
    PurposesResponse purposes() {
        return new PurposesResponse(consents.policyVersion(), Arrays.stream(ConsentPurpose.values())
                .map(purpose -> new PurposeResponse(
                        purpose, purpose.scopes().stream().sorted().toList(), purpose.lifetimeDays()))
                .toList());
    }

    @GetMapping
    List<Consent> list(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @RequestParam(defaultValue = "false") boolean activeOnly) {
        return consents.list(principal.tenantId(), principal.userId(), activeOnly);
    }

    @GetMapping("/{consentId}")
    Consent get(@AuthenticationPrincipal FinwatchUserPrincipal principal, @PathVariable UUID consentId) {
        return consents.get(principal.tenantId(), principal.userId(), consentId);
    }

    @PostMapping
    ResponseEntity<Consent> grant(
            @AuthenticationPrincipal FinwatchUserPrincipal principal, @Valid @RequestBody GrantRequest request) {
        Consent consent = consents.grant(
                principal.tenantId(),
                principal.userId(),
                request.providerCode(),
                null,
                request.purpose(),
                request.scopes(),
                request.policyVersion());
        return ResponseEntity.created(URI.create("/api/v1/consents/" + consent.id())).body(consent);
    }

    @PostMapping("/{consentId}/revocation")
    Consent revoke(@AuthenticationPrincipal FinwatchUserPrincipal principal, @PathVariable UUID consentId) {
        return consents.revoke(principal.tenantId(), principal.userId(), consentId);
    }

    record GrantRequest(
            @NotBlank @Size(max = 40) String providerCode,
            @NotNull ConsentPurpose purpose,
            @NotEmpty Set<@NotNull ConsentScope> scopes,
            @NotBlank @Size(max = 32) String policyVersion) {
    }

    record PurposesResponse(String policyVersion, List<PurposeResponse> purposes) {
    }

    record PurposeResponse(ConsentPurpose purpose, List<ConsentScope> scopes, int lifetimeDays) {
    }
}
