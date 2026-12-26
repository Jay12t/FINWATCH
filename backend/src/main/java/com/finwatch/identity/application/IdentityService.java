package com.finwatch.identity.application;

import com.finwatch.country.application.CountryService;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import com.finwatch.identity.infrastructure.JdbcPasskeyRepository;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.Residence;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.TokenRecord;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.UserRecord;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.SecurityQuestionRecord;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.VerificationCodeRecord;
import org.springframework.mail.MailException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class IdentityService {
    private static final Logger LOGGER = LoggerFactory.getLogger(IdentityService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int PASSWORD_MAX_BYTES = 72;
    private static final Duration VERIFICATION_CODE_TTL = Duration.ofMinutes(1);
    private static final Duration VERIFICATION_RESEND_DELAY = Duration.ofSeconds(60);
    private static final Duration VERIFICATION_RATE_WINDOW = Duration.ofHours(1);
    private static final int VERIFICATION_MAX_ATTEMPTS = 3;
    private static final int VERIFICATION_MAX_SENDS_PER_HOUR = 5;
    private static final Map<String, String> SECURITY_QUESTIONS = Map.of(
            "first_school", "What was the name of your first school?",
            "first_pet", "What was the name of your first pet?",
            "childhood_city", "In what city did you spend most of your childhood?");
    private final JdbcIdentityRepository repository;
    private final JdbcPasskeyRepository passkeys;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<EmailDelivery> emailDelivery;
    private final CountryService countries;
    private final SignInHistory history;

    public IdentityService(
            JdbcIdentityRepository repository,
            JdbcPasskeyRepository passkeys,
            PasswordEncoder passwordEncoder,
            ObjectProvider<EmailDelivery> emailDelivery,
            CountryService countries,
            SignInHistory history) {
        this.repository = repository;
        this.passkeys = passkeys;
        this.passwordEncoder = passwordEncoder;
        this.emailDelivery = emailDelivery;
        this.countries = countries;
        this.history = history;
    }

    @Transactional
    public void register(
            String suppliedEmail,
            String displayName,
            String password,
            LocalDate dateOfBirth,
            boolean termsAccepted,
            boolean privacyAccepted,
            String suppliedCountryCode,
            String termsVersion,
            String privacyVersion) {
        validatePassword(password, displayName, suppliedEmail);
        validateRegistrationEligibility(dateOfBirth, termsAccepted, privacyAccepted);
        String countryCode = countries.requireSelectable(suppliedCountryCode);
        EmailDelivery mailer = requireEmailDelivery();
        String email = normalizeEmail(suppliedEmail);
        if (repository.emailExists(email)) {
            return;
        }

        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        repository.createUser(
                userId,
                email,
                displayName.trim(),
                passwordEncoder.encode(password),
                dateOfBirth,
                countryCode,
                termsVersion,
                privacyVersion);
        repository.createPersonalTenant(tenantId, displayName.trim() + "'s finances");
        repository.createMembership(UUID.randomUUID(), tenantId, userId);
        repository.auditCountry(tenantId, userId, null, countryCode);

        sendVerificationCode(userId, email, mailer);
    }

    public Optional<Residence> residence(UUID userId) {
        return repository.findResidence(userId);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void resendVerificationCode(String suppliedEmail) {
        String email = normalizeEmail(suppliedEmail);
        repository.findUserByEmail(email)
                .filter(user -> "PENDING_VERIFICATION".equals(user.status()))
                .ifPresent(user -> {
                    LocalDateTime now = LocalDateTime.now();
                    if (repository.countEmailVerificationCodesSince(
                            user.id(), now.minus(VERIFICATION_RATE_WINDOW))
                            >= VERIFICATION_MAX_SENDS_PER_HOUR) {
                        throw new ResponseStatusException(
                                HttpStatus.TOO_MANY_REQUESTS,
                                "Too many verification requests. Try again later.");
                    }
                    repository.latestEmailVerificationCodeCreatedAt(user.id())
                            .filter(createdAt -> createdAt.plus(VERIFICATION_RESEND_DELAY).isAfter(now))
                            .ifPresent(createdAt -> {
                                throw new ResponseStatusException(
                                        HttpStatus.TOO_MANY_REQUESTS,
                                        "Please wait before requesting another verification code.");
                            });
                    sendVerificationCode(user.id(), email, requireEmailDelivery());
                });
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void verifyEmail(String suppliedEmail, String code) {
        String email = normalizeEmail(suppliedEmail);
        JdbcIdentityRepository.UserRecord user = repository.findUserByEmail(email)
                .filter(found -> "PENDING_VERIFICATION".equals(found.status()))
                .orElseThrow(() -> invalidToken());
        if (code == null || !code.matches("\\d{6}")) {
            throw invalidToken();
        }
        VerificationCodeRecord record = repository.findLatestEmailVerificationCode(user.id())
                .filter(found -> found.expiresAt().isAfter(LocalDateTime.now())
                        && found.attemptCount() < VERIFICATION_MAX_ATTEMPTS)
                .orElseThrow(() -> invalidToken());
        if (!passwordEncoder.matches(code, record.codeHash())) {
            repository.incrementEmailVerificationCodeAttempts(record.id());
            throw invalidToken();
        }
        if (repository.consumeEmailVerificationCode(record.id()) != 1) {
            throw invalidToken();
        }
        repository.activateUser(user.id());
    }

    @Transactional
    public void verifyEmail(String token) {
        TokenRecord record = repository.findEmailVerificationToken(tokenHash(token))
                .filter(found -> !found.consumed() && found.expiresAt().isAfter(LocalDateTime.now()))
                .orElseThrow(() -> invalidToken());
        if (repository.consumeEmailVerificationToken(record.id()) != 1) {
            throw invalidToken();
        }
        repository.activateUser(record.userId());
    }

    private void sendVerificationCode(UUID userId, String email, EmailDelivery mailer) {
        repository.invalidateEmailVerificationCodes(userId);
        String code = String.format(Locale.ROOT, "%06d", SECURE_RANDOM.nextInt(1_000_000));
        repository.createEmailVerificationCode(
                UUID.randomUUID(),
                userId,
                passwordEncoder.encode(code),
                LocalDateTime.now().plus(VERIFICATION_CODE_TTL));
        try {
            mailer.sendVerification(email, code);
        } catch (MailException exception) {
            logMailFailure("Verification", exception);
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Verification email could not be sent. Please try again later.",
                    exception);
        }
    }

    @Transactional
    public void requestPasswordReset(String suppliedEmail) {
        EmailDelivery mailer = requireEmailDelivery();
        String email = normalizeEmail(suppliedEmail);
        repository.findUserByEmail(email)
                .filter(user -> "ACTIVE".equals(user.status()))
                .ifPresent(user -> {
                    String token = newToken();
                    repository.createPasswordResetToken(
                            UUID.randomUUID(),
                            user.id(),
                            tokenHash(token),
                            LocalDateTime.now().plusMinutes(30));
                    try {
                        mailer.sendPasswordReset(email, token);
                    } catch (MailException exception) {
                        logMailFailure("Recovery", exception);
                        throw new ResponseStatusException(
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "Recovery email could not be sent. Please try again later.",
                                exception);
                    }
                });
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void resetPassword(String token, String newPassword, String securityAnswer) {
        validatePassword(newPassword);
        TokenRecord record = repository.findPasswordResetToken(tokenHash(token))
                .filter(found -> !found.consumed() && found.expiresAt().isAfter(LocalDateTime.now()))
                .orElseThrow(() -> invalidToken());
        SecurityQuestionRecord question = repository.findSecurityQuestion(record.userId()).orElse(null);
        if (question != null
                && (securityAnswer == null
                        || !passwordEncoder.matches(normalizeAnswer(securityAnswer), question.answerHash()))) {
            repository.incrementPasswordResetAttempts(record.id());
            throw invalidToken();
        }
        if (repository.consumePasswordResetToken(record.id()) != 1) {
            throw invalidToken();
        }
        repository.updatePassword(record.userId(), passwordEncoder.encode(newPassword));
        // Someone may be recovering from a break-in, so no other way in survives.
        passkeys.removeAll(record.userId());
        history.record(record.userId(), SignInHistory.Action.PASSWORD_RESET);
    }

    /** Ends every other session, because it raises the person's credential version. */
    @Transactional
    public void changePassword(UUID userId, String currentPassword, String newPassword) {
        validatePassword(newPassword);
        String currentHash = repository.lockPasswordHash(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "An active user is required."));
        if (!passwordEncoder.matches(currentPassword, currentHash)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Your current password is not correct.");
        }
        if (passwordEncoder.matches(newPassword, currentHash)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Choose a password that is different from the current one.");
        }
        repository.updatePassword(userId, passwordEncoder.encode(newPassword));
        history.record(userId, SignInHistory.Action.PASSWORD_CHANGED);
    }

    @Transactional
    public void configureSecurityQuestion(UUID userId, String questionId, String answer) {
        if (!SECURITY_QUESTIONS.containsKey(questionId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a supported security question.");
        }
        String normalizedAnswer = normalizeAnswer(answer);
        if (normalizedAnswer.length() < 3 || normalizedAnswer.length() > 200) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Security answers must be between 3 and 200 characters.");
        }
        repository.saveSecurityQuestion(userId, questionId, passwordEncoder.encode(normalizedAnswer));
    }

    public String securityQuestionForReset(String token) {
        TokenRecord record = repository.findPasswordResetToken(tokenHash(token))
                .filter(found -> !found.consumed() && found.expiresAt().isAfter(LocalDateTime.now()))
                .orElseThrow(() -> invalidToken());
        return repository.findSecurityQuestion(record.userId())
                .map(SecurityQuestionRecord::questionId)
                .map(SECURITY_QUESTIONS::get)
                .orElse(null);
    }

    private EmailDelivery requireEmailDelivery() {
        EmailDelivery mailer = emailDelivery.getIfAvailable();
        if (mailer == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Email delivery is not configured; registration and recovery are unavailable");
        }
        return mailer;
    }

    private static void logMailFailure(String messageType, MailException exception) {
        Throwable cause = exception.getMostSpecificCause();
        LOGGER.warn(
                "{} email delivery failed; exceptionType={}, causeType={}",
                messageType,
                exception.getClass().getSimpleName(),
                cause.getClass().getSimpleName());
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeAnswer(String answer) {
        if (answer == null) {
            return "";
        }
        return Normalizer.normalize(answer, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
    }

    private static void validateRegistrationEligibility(
            LocalDate dateOfBirth, boolean termsAccepted, boolean privacyAccepted) {
        if (dateOfBirth == null || dateOfBirth.isAfter(LocalDate.now().minusYears(18))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You must be at least 18 to register.");
        }
        if (!termsAccepted || !privacyAccepted) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Accept the Terms of Service and Privacy Policy to continue.");
        }
    }

    private static void validatePassword(String password, String... personal) {
        if (password.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Password must not exceed 72 UTF-8 bytes");
        }
        if (CommonPasswords.isTooEasy(password, personal)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "That password is too easy to guess. Try a few words together, such as a short phrase.");
        }
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] tokenHash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }

    private static ResponseStatusException invalidToken() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "The token is invalid or expired");
    }
}
