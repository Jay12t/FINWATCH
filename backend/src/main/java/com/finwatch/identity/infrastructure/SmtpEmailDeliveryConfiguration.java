package com.finwatch.identity.infrastructure;

import com.finwatch.identity.application.EmailDelivery;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

@Configuration
@ConditionalOnProperty(name = "finwatch.email.smtp.enabled", havingValue = "true")
public class SmtpEmailDeliveryConfiguration {
    private static final String SENDER_NAME = "FINWATCH";

    @Bean
    JavaMailSender javaMailSender(
            @Value("${SMTP_HOST}") String host,
            @Value("${SMTP_PORT:587}") int port,
            @Value("${SMTP_USERNAME}") String username,
            @Value("${SMTP_PASSWORD}") String password,
            @Value("${finwatch.email.smtp.tls-mode:}") String tlsMode) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setUsername(username);
        sender.setPassword(password);
        Properties properties = sender.getJavaMailProperties();
        properties.setProperty("mail.smtp.auth", "true");
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        configureTls(properties, tlsMode);
        return sender;
    }

    private static void configureTls(Properties properties, String configuredMode) {
        if (configuredMode == null || configuredMode.isBlank()) {
            throw new IllegalStateException(
                    "SMTP_TLS_MODE is required and must be STARTTLS or IMPLICIT_TLS.");
        }

        SmtpTlsMode mode;
        try {
            mode = SmtpTlsMode.valueOf(configuredMode.trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "Unsupported SMTP_TLS_MODE. Supported values are STARTTLS and IMPLICIT_TLS.",
                    exception);
        }

        switch (mode) {
            case STARTTLS -> {
                properties.setProperty("mail.smtp.ssl.enable", "false");
                properties.setProperty("mail.smtp.starttls.enable", "true");
                properties.setProperty("mail.smtp.starttls.required", "true");
            }
            case IMPLICIT_TLS -> {
                properties.setProperty("mail.smtp.ssl.enable", "true");
                properties.setProperty("mail.smtp.starttls.enable", "false");
                properties.setProperty("mail.smtp.starttls.required", "false");
            }
        }
    }

    private enum SmtpTlsMode {
        STARTTLS,
        IMPLICIT_TLS
    }

    @Bean
    EmailDelivery emailDelivery(
            JavaMailSender sender,
            @Value("${finwatch.email.from}") String from,
            @Value("${finwatch.frontend-url}") String frontendUrl,
            @Value("${finwatch.email.links.instagram:}") String instagramUrl,
            @Value("${finwatch.email.links.telegram:}") String telegramUrl,
            @Value("${finwatch.email.links.contact:}") String contactEmail) {
        // Without this, a trailing slash in the setting would make "//reset-password" links.
        String siteUrl = frontendUrl.trim().replaceAll("/+$", "");
        BrandedEmailTemplate template = new BrandedEmailTemplate(
                siteUrl,
                new BrandedEmailTemplate.Links(instagramUrl, telegramUrl, contactEmail));
        return new SmtpEmailDelivery(sender, from, siteUrl, template);
    }

    private record SmtpEmailDelivery(
            JavaMailSender sender, String from, String frontendUrl, BrandedEmailTemplate template)
            implements EmailDelivery {

        @Override
        public void sendVerification(String email, String code) {
            send(email, "Verify your FINWATCH email", template.verification(code));
        }

        @Override
        public void sendPasswordReset(String email, String token) {
            send(email, "Reset your FINWATCH password",
                    template.passwordReset(frontendUrl + "/reset-password?token=" + token));
        }

        private void send(String email, String subject, BrandedEmailTemplate.Content content) {
            sender.send(message -> {
                MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
                // Only the address is configurable. People must always see the product, not a person's name.
                helper.setFrom(new InternetAddress(from).getAddress(), SENDER_NAME);
                helper.setTo(email);
                helper.setSubject(subject);
                helper.setText(content.text(), content.html());
                helper.addInline(BrandedEmailTemplate.LOGO_ID, new ClassPathResource(BrandedEmailTemplate.LOGO_FILE), "image/png");
            });
        }
    }
}
