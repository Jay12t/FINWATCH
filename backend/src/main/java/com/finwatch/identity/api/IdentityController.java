package com.finwatch.identity.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.application.IdentityService;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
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
    private final AuthenticationManager authenticationManager;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final String termsVersion;
    private final String privacyVersion;

    public IdentityController(
            IdentityService identityService,
            AuthenticationManager authenticationManager,
            SessionAuthenticationStrategy sessionAuthenticationStrategy,
            SecurityContextRepository securityContextRepository,
            @Value("${finwatch.legal.terms-version}") String termsVersion,
            @Value("${finwatch.legal.privacy-version}") String privacyVersion) {
        this.identityService = identityService;
        this.authenticationManager = authenticationManager;
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.securityContextRepository = securityContextRepository;
        this.termsVersion = termsVersion;
        this.privacyVersion = privacyVersion;
    }

    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken csrfToken) {
        return new CsrfResponse(csrfToken.getHeaderName(), csrfToken.getToken());
    }

    @PostMapping("/register")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.ACCEPTED)
    public MessageResponse register(@Valid @RequestBody RegisterRequest request) {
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
    public MessageResponse resendVerification(@Valid @RequestBody EmailRequest request) {
        identityService.resendVerificationCode(request.email());
        return new MessageResponse(
                "If the supplied address has a pending account, a verification code will be sent.");
    }

    @PostMapping("/login")
    public CurrentUserResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(
                            request.email().trim().toLowerCase(Locale.ROOT),
                            request.password()));
        } catch (AuthenticationException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }

        servletRequest.getSession(true);
        sessionAuthenticationStrategy.onAuthentication(authentication, servletRequest, servletResponse);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, servletRequest, servletResponse);
        return currentUser((FinwatchUserPrincipal) authentication.getPrincipal());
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
    public RecoveryResponse requestPasswordRecovery(@Valid @RequestBody EmailRequest request) {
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
            @NotBlank @Size(min = 2, max = 2) String countryCode) {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 1024) String password) {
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
        private static CurrentUserResponse from(FinwatchUserPrincipal principal, Residence residence) {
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
