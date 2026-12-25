package com.finwatch.identity.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class SmtpEmailDeliveryConfigurationTest {
    private final SmtpEmailDeliveryConfiguration configuration = new SmtpEmailDeliveryConfiguration();

    @Test
    void startTlsRequiresStartTlsAndKeepsAuthenticationAndIdentityChecksEnabled() {
        Properties properties = senderFor("STARTTLS").getJavaMailProperties();

        assertThat(properties)
                .containsEntry("mail.smtp.auth", "true")
                .containsEntry("mail.smtp.ssl.checkserveridentity", "true")
                .containsEntry("mail.smtp.ssl.enable", "false")
                .containsEntry("mail.smtp.starttls.enable", "true")
                .containsEntry("mail.smtp.starttls.required", "true");
        assertConnectionTimeoutsUnchanged(properties);
    }

    @Test
    void implicitTlsEnablesSslAndDisablesStartTlsWithoutWeakeningAuthentication() {
        Properties properties = senderFor("IMPLICIT_TLS").getJavaMailProperties();

        assertThat(properties)
                .containsEntry("mail.smtp.auth", "true")
                .containsEntry("mail.smtp.ssl.checkserveridentity", "true")
                .containsEntry("mail.smtp.ssl.enable", "true")
                .containsEntry("mail.smtp.starttls.enable", "false")
                .containsEntry("mail.smtp.starttls.required", "false");
        assertConnectionTimeoutsUnchanged(properties);
    }

    @Test
    void missingTlsModeIsRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> senderFor(null))
                .withMessage("SMTP_TLS_MODE is required and must be STARTTLS or IMPLICIT_TLS.");
        assertThatIllegalStateException()
                .isThrownBy(() -> senderFor("  "))
                .withMessage("SMTP_TLS_MODE is required and must be STARTTLS or IMPLICIT_TLS.");
    }

    @Test
    void unsupportedTlsModeIsRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> senderFor("SSL"))
                .withMessage("Unsupported SMTP_TLS_MODE. Supported values are STARTTLS and IMPLICIT_TLS.");
    }

    private JavaMailSenderImpl senderFor(String tlsMode) {
        JavaMailSender sender = configuration.javaMailSender(
                "smtp.example.test",
                587,
                "user@example.test",
                "placeholder-password",
                tlsMode);
        return (JavaMailSenderImpl) sender;
    }

    private static void assertConnectionTimeoutsUnchanged(Properties properties) {
        assertThat(properties).doesNotContainKeys(
                "mail.smtp.connectiontimeout",
                "mail.smtp.timeout",
                "mail.smtp.writetimeout");
    }
}
