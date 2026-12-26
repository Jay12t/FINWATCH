package com.finwatch.identity.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.application.OnboardingService;
import com.finwatch.identity.application.OnboardingService.OnboardingStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/onboarding")
public class OnboardingController {
    private final OnboardingService onboardingService;

    public OnboardingController(OnboardingService onboardingService) {
        this.onboardingService = onboardingService;
    }

    @GetMapping
    public OnboardingStatus status(Authentication authentication) {
        return onboardingService.status(principal(authentication).userId());
    }

    @PutMapping("/profile")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void completeProfile(
            Authentication authentication,
            @Valid @RequestBody ProfileRequest request) {
        FinwatchUserPrincipal principal = principal(authentication);
        onboardingService.completeProfile(principal.tenantId(), principal.userId(), request.countryCode());
    }

    private static FinwatchUserPrincipal principal(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required.");
        }
        return principal;
    }

    public record ProfileRequest(@NotBlank @Size(min = 2, max = 2) String countryCode) {
    }
}
