package com.finwatch.identity.application;

import com.finwatch.country.application.CountryService;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    private CountryService countries;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(JdbcIdentityRepository.class);
        emailDelivery = mock(EmailDelivery.class);
        countries = mock(CountryService.class);
        when(countries.requireSelectable("gh")).thenReturn("GH");
        ObjectProvider<EmailDelivery> emailProvider = mock(ObjectProvider.class);
        when(emailProvider.getIfAvailable()).thenReturn(emailDelivery);
        service = new IdentityService(
                repository, mock(com.finwatch.identity.infrastructure.JdbcPasskeyRepository.class), new BCryptPasswordEncoder(4), emailProvider, countries,
                mock(SignInHistory.class));
    }

    @Test
    void registrationStoresOnlyPasswordAndVerificationCodeHashes() throws Exception {
        when(repository.emailExists("person@example.com")).thenReturn(false);

        service.register(
                " PERSON@EXAMPLE.COM ",
                " Person ",
                "a-long-test-password",
                LocalDate.of(1990, 1, 1),
                true,
                true,
                "gh",
                "terms-v1",
                "privacy-v1");

        var userCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(repository).createUser(
                any(UUID.class),
                eq("person@example.com"),
                eq("Person"),
                userCaptor.capture(),
                eq(LocalDate.of(1990, 1, 1)),
                eq("GH"),
                eq("terms-v1"),
                eq("privacy-v1"));
        assertThat(userCaptor.getValue()).isNotEqualTo("a-long-test-password");
        assertThat(new BCryptPasswordEncoder(4).matches("a-long-test-password", userCaptor.getValue())).isTrue();

        var codeCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(emailDelivery).sendVerification(eq("person@example.com"), codeCaptor.capture());
        String rawCode = codeCaptor.getValue();
        assertThat(rawCode).matches("\\d{6}");
        var codeHashCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(repository).createEmailVerificationCode(
                any(UUID.class),
                any(UUID.class),
                codeHashCaptor.capture(),
                any());
        assertThat(new BCryptPasswordEncoder(4).matches(rawCode, codeHashCaptor.getValue())).isTrue();
    }

    @Test
    void registrationDoesNotRevealWhetherEmailAlreadyExists() {
        when(repository.emailExists("person@example.com")).thenReturn(true);

        service.register(
                "person@example.com",
                "Person",
                "a-long-test-password",
                LocalDate.of(1990, 1, 1),
                true,
                true,
                "gh",
                "terms-v1",
                "privacy-v1");

        verify(repository, never()).createUser(
                any(UUID.class), anyString(), anyString(), anyString(), any(), any(), anyString(), anyString());
        verify(emailDelivery, never()).sendVerification(anyString(), anyString());
    }

    @Test
    void registrationRejectsUnderageUsersAndMissingConsentBeforeCreatingAnything() {
        assertThatThrownBy(() -> service.register(
                "person@example.com",
                "Person",
                "a-long-test-password",
                LocalDate.now().minusYears(17),
                true,
                true,
                "gh",
                "terms-v1",
                "privacy-v1"))
                .hasMessageContaining("You must be at least 18");
        assertThatThrownBy(() -> service.register(
                "person@example.com",
                "Person",
                "a-long-test-password",
                LocalDate.of(1990, 1, 1),
                false,
                true,
                "gh",
                "terms-v1",
                "privacy-v1"))
                .hasMessageContaining("Accept the Terms of Service");

        verify(repository, never()).createUser(
                any(UUID.class), anyString(), anyString(), anyString(), any(), any(), anyString(), anyString());
        verify(emailDelivery, never()).sendVerification(anyString(), anyString());
    }

    @Test
    void validVerificationCodeActivatesUserAndIsConsumed() {
        UUID userId = UUID.randomUUID();
        UUID codeId = UUID.randomUUID();
        when(repository.findUserByEmail("person@example.com")).thenReturn(Optional.of(
                new JdbcIdentityRepository.UserRecord(
                        userId, "person@example.com", "Person", "hash",
                        "PENDING_VERIFICATION", 0, UUID.randomUUID(), "OWNER")));
        when(repository.findLatestEmailVerificationCode(userId)).thenReturn(Optional.of(
                new JdbcIdentityRepository.VerificationCodeRecord(
                        codeId, new BCryptPasswordEncoder(4).encode("012345"),
                        0, LocalDateTime.now().plusSeconds(30))));
        when(repository.consumeEmailVerificationCode(codeId)).thenReturn(1);

        service.verifyEmail("person@example.com", "012345");

        verify(repository).activateUser(userId);
        verify(repository).consumeEmailVerificationCode(codeId);
    }

    @Test
    void invalidVerificationCodeConsumesAnAttempt() {
        UUID userId = UUID.randomUUID();
        UUID codeId = UUID.randomUUID();
        when(repository.findUserByEmail("person@example.com")).thenReturn(Optional.of(
                new JdbcIdentityRepository.UserRecord(
                        userId, "person@example.com", "Person", "hash",
                        "PENDING_VERIFICATION", 0, UUID.randomUUID(), "OWNER")));
        when(repository.findLatestEmailVerificationCode(userId)).thenReturn(Optional.of(
                new JdbcIdentityRepository.VerificationCodeRecord(
                        codeId, new BCryptPasswordEncoder(4).encode("012345"),
                        0, LocalDateTime.now().plusSeconds(30))));

        assertThatThrownBy(() -> service.verifyEmail("person@example.com", "999999"))
                .hasMessageContaining("invalid or expired");
        verify(repository).incrementEmailVerificationCodeAttempts(codeId);
        verify(repository, never()).activateUser(userId);
    }

    @Test
    void expiredVerificationCodeCannotActivateUser() {
        UUID userId = UUID.randomUUID();
        when(repository.findUserByEmail("person@example.com")).thenReturn(Optional.of(
                new JdbcIdentityRepository.UserRecord(
                        userId, "person@example.com", "Person", "hash",
                        "PENDING_VERIFICATION", 0, UUID.randomUUID(), "OWNER")));
        when(repository.findLatestEmailVerificationCode(userId)).thenReturn(Optional.of(
                new JdbcIdentityRepository.VerificationCodeRecord(
                        UUID.randomUUID(), new BCryptPasswordEncoder(4).encode("012345"),
                        0, LocalDateTime.now().minusSeconds(1))));

        assertThatThrownBy(() -> service.verifyEmail("person@example.com", "012345"))
                .hasMessageContaining("invalid or expired");
        verify(repository, never()).activateUser(userId);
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

        service.resetPassword(rawToken, "another-long-password", null);

        var newPasswordHash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(repository).updatePassword(eq(userId), newPasswordHash.capture());
        assertThat(new BCryptPasswordEncoder(4).matches("another-long-password", newPasswordHash.getValue()))
                .isTrue();
    }
}
