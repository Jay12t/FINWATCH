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
        return onboardingService.status(userId(authentication));
    }

    @PutMapping("/profile")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void completeProfile(
            Authentication authentication,
            @Valid @RequestBody ProfileRequest request) {
        onboardingService.completeProfile(userId(authentication), request.countryCode());
    }

    private static java.util.UUID userId(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required.");
        }
        return principal.userId();
    }

    public record ProfileRequest(@NotBlank @Size(min = 2, max = 2) String countryCode) {
    }
}
