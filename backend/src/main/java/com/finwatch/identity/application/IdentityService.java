package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.TokenRecord;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.UserRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

@Service
public class IdentityService {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int PASSWORD_MAX_BYTES = 72;
    private final JdbcIdentityRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<EmailDelivery> emailDelivery;

    public IdentityService(
            JdbcIdentityRepository repository,
            PasswordEncoder passwordEncoder,
            ObjectProvider<EmailDelivery> emailDelivery) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.emailDelivery = emailDelivery;
    }

    @Transactional
    public void register(String suppliedEmail, String displayName, String password) {
        EmailDelivery mailer = requireEmailDelivery();
        validatePassword(password);
        String email = normalizeEmail(suppliedEmail);
        if (repository.emailExists(email)) {
            return;
        }

        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        repository.createUser(userId, email, displayName.trim(), passwordEncoder.encode(password));
        repository.createPersonalTenant(tenantId, displayName.trim() + "'s finances");
        repository.createMembership(UUID.randomUUID(), tenantId, userId);

        String token = newToken();
        repository.createEmailVerificationToken(
                UUID.randomUUID(), userId, tokenHash(token), LocalDateTime.now().plusHours(24));
        mailer.sendVerification(email, token);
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
                    mailer.sendPasswordReset(email, token);
                });
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        validatePassword(newPassword);
        TokenRecord record = repository.findPasswordResetToken(tokenHash(token))
                .filter(found -> !found.consumed() && found.expiresAt().isAfter(LocalDateTime.now()))
                .orElseThrow(() -> invalidToken());
        if (repository.consumePasswordResetToken(record.id()) != 1) {
            throw invalidToken();
        }
        repository.updatePassword(record.userId(), passwordEncoder.encode(newPassword));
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

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static void validatePassword(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Password must not exceed 72 UTF-8 bytes");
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
