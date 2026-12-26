package com.finwatch.identity.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.finwatch.identity.api.IdentityController.CurrentUserResponse;
import com.finwatch.identity.application.AttemptLimiter;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.application.IdentityService;
import com.finwatch.identity.application.PasskeyService;
import com.finwatch.identity.application.SignInHistory;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.Residence;
import com.finwatch.identity.infrastructure.JdbcPasskeyRepository.Passkey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialCreationOptions;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRequestOptions;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth/passkeys")
public class PasskeyController {
    private final PasskeyService passkeys;
    private final IdentityService identities;
    private final AttemptLimiter limiter;
    private final PasskeyChallenges challenges;
    private final SessionOpener sessions;
    private final SignInHistory history;

    PasskeyController(
            PasskeyService passkeys,
            IdentityService identities,
            AttemptLimiter limiter,
            PasskeyChallenges challenges,
            SessionOpener sessions,
            SignInHistory history) {
        this.passkeys = passkeys;
        this.identities = identities;
        this.limiter = limiter;
        this.challenges = challenges;
        this.sessions = sessions;
        this.history = history;
    }

    @GetMapping
    public List<Passkey> list(@AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return passkeys.list(principal.userId());
    }

    /** Wrong passwords count towards the sign-in limits, as they do for a password change. */
    @PostMapping("/options")
    public JsonNode beginRegistration(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @Valid @RequestBody PasswordRequest request,
            HttpServletRequest servletRequest) {
        limiter.beforeSignIn(principal.email(), servletRequest.getRemoteAddr());
        PublicKeyCredentialCreationOptions options = passkeys.beginRegistration(principal, request.password());
        limiter.signedIn(principal.email(), servletRequest.getRemoteAddr());
        challenges.remember(servletRequest, options);
        return passkeys.toJson(options);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void register(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest servletRequest) {
        PublicKeyCredentialCreationOptions options = challenges
                .take(servletRequest, PublicKeyCredentialCreationOptions.class)
                .orElseThrow(PasskeyService::refused);
        passkeys.register(principal, options, request.name(), request.credential());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @PathVariable UUID id,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        passkeys.remove(principal, id);
        // Every session was just ended, so the one in use has to be opened again.
        sessions.open(passkeys.reload(principal), servletRequest, servletResponse);
    }

    @PostMapping("/sign-in/options")
    public JsonNode beginSignIn(HttpServletRequest servletRequest) {
        limiter.beforePasskey(servletRequest.getRemoteAddr());
        PublicKeyCredentialRequestOptions options = passkeys.beginSignIn();
        challenges.remember(servletRequest, options);
        return passkeys.toJson(options);
    }

    @PostMapping("/sign-in")
    public CurrentUserResponse signIn(
            @Valid @RequestBody SignInRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        PublicKeyCredentialRequestOptions options = challenges
                .take(servletRequest, PublicKeyCredentialRequestOptions.class)
                .orElseThrow(PasskeyService::signInRefused);
        FinwatchUserPrincipal principal = passkeys.signIn(options, request.credential());
        history.signedIn(principal.userId(), SignInHistory.Action.SIGNED_IN_WITH_PASSKEY);
        sessions.open(principal, servletRequest, servletResponse);
        limiter.passkeyAccepted(servletRequest.getRemoteAddr());
        return CurrentUserResponse.from(
                principal, identities.residence(principal.userId()).orElse(new Residence(null, null)));
    }

    public record PasswordRequest(@NotBlank @Size(max = 1024) String password) {
    }

    public record RegisterRequest(@NotBlank @Size(max = 60) String name, @NotNull JsonNode credential) {
    }

    public record SignInRequest(@NotNull JsonNode credential) {
    }
}
