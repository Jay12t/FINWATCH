package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdentityServiceTest {
    private JdbcIdentityRepository repository;
    private EmailDelivery emailDelivery;
    private IdentityService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(JdbcIdentityRepository.class);
        emailDelivery = mock(EmailDelivery.class);
        ObjectProvider<EmailDelivery> emailProvider = mock(ObjectProvider.class);
        when(emailProvider.getIfAvailable()).thenReturn(emailDelivery);
        service = new IdentityService(repository, new BCryptPasswordEncoder(4), emailProvider);
    }

    @Test
    void registrationStoresOnlyPasswordAndVerificationTokenHashes() throws Exception {
        when(repository.emailExists("person@example.com")).thenReturn(false);

        service.register(" PERSON@EXAMPLE.COM ", " Person ", "a-long-test-password");

        var userCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(repository).createUser(any(UUID.class), eq("person@example.com"), eq("Person"), userCaptor.capture());
        assertThat(userCaptor.getValue()).isNotEqualTo("a-long-test-password");
        assertThat(new BCryptPasswordEncoder(4).matches("a-long-test-password", userCaptor.getValue())).isTrue();

        var tokenCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(emailDelivery).sendVerification(eq("person@example.com"), tokenCaptor.capture());
        String rawToken = tokenCaptor.getValue();
        assertThat(rawToken).hasSize(43);
        verify(repository).createEmailVerificationToken(
                any(UUID.class),
                any(UUID.class),
                eq(MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8))),
                any());
    }

    @Test
    void registrationDoesNotRevealWhetherEmailAlreadyExists() {
        when(repository.emailExists("person@example.com")).thenReturn(true);

        service.register("person@example.com", "Person", "a-long-test-password");

        verify(repository, never()).createUser(any(), anyString(), anyString(), anyString());
        verify(emailDelivery, never()).sendVerification(anyString(), anyString());
    }

    @Test
    void passwordResetStoresNewPasswordAndAdvancesCredentialVersion() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        when(repository.findUserByEmail("person@example.com")).thenReturn(Optional.of(
                new JdbcIdentityRepository.UserRecord(
                        userId,
                        "person@example.com",
                        "Person",
                        "old-hash",
                        "ACTIVE",
                        0,
                        tenantId,
                        "OWNER")));
        service.requestPasswordReset("person@example.com");

        var sentToken = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(emailDelivery).sendPasswordReset(eq("person@example.com"), sentToken.capture());
        String rawToken = sentToken.getValue();
        UUID resetTokenId = UUID.randomUUID();
        when(repository.findPasswordResetToken(
                MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8))))
                .thenReturn(Optional.of(new JdbcIdentityRepository.TokenRecord(
                        resetTokenId, userId, LocalDateTime.now().plusMinutes(10), false)));
        when(repository.consumePasswordResetToken(resetTokenId)).thenReturn(1);

        service.resetPassword(rawToken, "another-long-password");

        var newPasswordHash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(repository).updatePassword(eq(userId), newPasswordHash.capture());
        assertThat(new BCryptPasswordEncoder(4).matches("another-long-password", newPasswordHash.getValue()))
                .isTrue();
    }
}
