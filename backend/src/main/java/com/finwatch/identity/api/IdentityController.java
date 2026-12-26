package com.finwatch.identity.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.application.AttemptLimiter;
import com.finwatch.identity.application.IdentityService;
import com.finwatch.identity.application.RegistrationGate;
import com.finwatch.identity.application.SignInHistory;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.Residence;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class IdentityController {
    private final IdentityService identityService;
    private final AttemptLimiter limiter;
    private final AuthenticationManager authenticationManager;
    private final SessionOpener sessions;
    private final SignInHistory history;
    private final RegistrationGate gate;
    private final String termsVersion;
    private final String privacyVersion;

    public IdentityController(
            IdentityService identityService,
            AttemptLimiter limiter,
            AuthenticationManager authenticationManager,
            SessionOpener sessions,
            SignInHistory history,
            RegistrationGate gate,
            @Value("${finwatch.legal.terms-version}") String termsVersion,
            @Value("${finwatch.legal.privacy-version}") String privacyVersion) {
        this.identityService = identityService;
        this.limiter = limiter;
        this.authenticationManager = authenticationManager;
        this.sessions = sessions;
        this.history = history;
        this.gate = gate;
        this.termsVersion = termsVersion;
        this.privacyVersion = privacyVersion;
    }

    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken csrfToken) {
        return new CsrfResponse(csrfToken.getHeaderName(), csrfToken.getToken());
    }

    @GetMapping("/registration")
    public RegistrationResponse registration() {
        return new RegistrationResponse(gate.invitationRequired());
    }

    @PostMapping("/register")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.ACCEPTED)
    public MessageResponse register(
            @Valid @RequestBody RegisterRequest request, HttpServletRequest servletRequest) {
        limiter.beforeEmail(servletRequest.getRemoteAddr());
        gate.check(request.inviteCode());
        identityService.register(
                request.email(),
                request.displayName(),
                request.password(),
                request.dateOfBirth(),
                request.termsAccepted(),
                request.privacyAccepted(),
                request.countryCode(),
                termsVersion,
                privacyVersion);
        return new MessageResponse(
                "If the supplied address is eligible, verification instructions will be sent.");
    }

    @PostMapping("/verification-resend")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.ACCEPTED)
    public MessageResponse resendVerification(
            @Valid @RequestBody EmailRequest request, HttpServletRequest servletRequest) {
        limiter.beforeEmail(servletRequest.getRemoteAddr());
        identityService.resendVerificationCode(request.email());
        return new MessageResponse(
                "If the supplied address has a pending account, a verification code will be sent.");
    }

    @PostMapping("/login")
    public CurrentUserResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        limiter.beforeSignIn(request.email(), servletRequest.getRemoteAddr());
        Authentication authentication;
        try {
            authentication = authenticate(request.email(), request.password());
        } catch (AuthenticationException exception) {
            if (exception instanceof BadCredentialsException) {
                history.signInFailed(request.email());
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        FinwatchUserPrincipal principal = (FinwatchUserPrincipal) authentication.getPrincipal();
        history.signedIn(principal.userId(), SignInHistory.Action.SIGNED_IN);
        sessions.open(authentication, servletRequest, servletResponse);
        limiter.signedIn(request.email(), servletRequest.getRemoteAddr());
        return currentUser(principal);
    }

    private Authentication authenticate(String email, String password) {
        return authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(email.trim().toLowerCase(Locale.ROOT), password));
    }

    /** Wrong passwords count towards the sign-in limits, so an open session cannot be used to guess. */
    @PostMapping("/password-change")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(
            Authentication authentication,
            @Valid @RequestBody ChangePasswordRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        limiter.beforeSignIn(principal.email(), servletRequest.getRemoteAddr());
        identityService.changePassword(principal.userId(), request.currentPassword(), request.newPassword());
        limiter.signedIn(principal.email(), servletRequest.getRemoteAddr());
        // This session was opened with the old password, so it has to be opened again.
        sessions.open(authenticate(principal.email(), request.newPassword()), servletRequest, servletResponse);
    }

    @GetMapping("/me")
    public CurrentUserResponse currentUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return currentUser(principal);
    }

    private CurrentUserResponse currentUser(FinwatchUserPrincipal principal) {
        // Read fresh rather than from the session, because users can change their country.
        return CurrentUserResponse.from(
                principal, identityService.residence(principal.userId()).orElse(new Residence(null, null)));
    }

    @PostMapping("/verify-email")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyEmail(@Valid @RequestBody VerificationRequest request) {
        if (request.token() != null && !request.token().isBlank()) {
            identityService.verifyEmail(request.token());
        } else {
            identityService.verifyEmail(request.email(), request.code());
        }
    }

    @PostMapping("/password-recovery")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.ACCEPTED)
    public RecoveryResponse requestPasswordRecovery(
            @Valid @RequestBody EmailRequest request, HttpServletRequest servletRequest) {
        limiter.beforeRecovery(request.email(), servletRequest.getRemoteAddr());
        identityService.requestPasswordReset(request.email());
        return new RecoveryResponse("If an eligible account exists, password recovery instructions will be sent.");
    }

    @PostMapping("/password-reset")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        identityService.resetPassword(request.token(), request.newPassword(), request.securityAnswer());
    }

    @PostMapping("/password-reset/challenge")
    public ResetChallengeResponse passwordResetChallenge(@Valid @RequestBody TokenRequest request) {
        return new ResetChallengeResponse(identityService.securityQuestionForReset(request.token()));
    }

    @PostMapping("/security-question")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    public void configureSecurityQuestion(
            Authentication authentication,
            @Valid @RequestBody SecurityQuestionRequest request) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        identityService.configureSecurityQuestion(
                principal.userId(), request.questionId(), request.answer());
    }

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 1, max = 80) String displayName,
            @NotBlank @Size(min = 12, max = 1024) String password,
            @jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.Past LocalDate dateOfBirth,
            boolean termsAccepted,
            boolean privacyAccepted,
            @NotBlank @Size(min = 2, max = 2) String countryCode,
            @Size(max = 100) String inviteCode) {
    }

    public record RegistrationResponse(boolean invitationRequired) {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 1024) String password) {
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 1024) String currentPassword,
            @NotBlank @Size(min = 12, max = 1024) String newPassword) {
    }

    public record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    public record TokenRequest(@NotBlank @Size(max = 128) String token) {
    }

    public record VerificationRequest(
            @Email @Size(max = 254) String email,
            @Size(min = 6, max = 6) String code,
            @Size(max = 128) String token) {
        @AssertTrue(message = "Provide either a verification token or an email and six-digit code.")
        public boolean isValid() {
            boolean hasToken = token != null && !token.isBlank();
            boolean hasCode = email != null && !email.isBlank()
                    && code != null && code.matches("\\d{6}");
            return hasToken ^ hasCode;
        }
    }

    public record SecurityQuestionRequest(
            @NotBlank @Size(max = 48) String questionId,
            @NotBlank @Size(min = 3, max = 200) String answer) {
    }

    public record ResetChallengeResponse(String securityQuestion) {
    }

    public record ResetPasswordRequest(
            @NotBlank @Size(max = 128) String token,
            @NotBlank @Size(min = 12, max = 1024) String newPassword,
            @Size(max = 200) String securityAnswer) {
    }

    public record CsrfResponse(String headerName, String token) {
    }

    public record RecoveryResponse(String message) {
    }

    public record MessageResponse(String message) {
    }

    public record CurrentUserResponse(
            UUID id,
            UUID tenantId,
            String email,
            String displayName,
            String role,
            String countryCode,
            String defaultCurrency) {
        static CurrentUserResponse from(FinwatchUserPrincipal principal, Residence residence) {
            return new CurrentUserResponse(
                    principal.userId(),
                    principal.tenantId(),
                    principal.email(),
                    principal.displayName(),
                    principal.role(),
                    residence.countryCode(),
                    residence.currencyCode());
        }
    }
}
