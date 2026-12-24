package com.finwatch.identity.infrastructure;

import com.finwatch.identity.application.EmailDelivery;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.Properties;

@Configuration
@ConditionalOnProperty(name = "finwatch.email.smtp.enabled", havingValue = "true")
public class SmtpEmailDeliveryConfiguration {

    @Bean
    JavaMailSender javaMailSender(
            @Value("${SMTP_HOST}") String host,
            @Value("${SMTP_PORT:587}") int port,
            @Value("${SMTP_USERNAME}") String username,
            @Value("${SMTP_PASSWORD}") String password) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setUsername(username);
        sender.setPassword(password);
        Properties properties = sender.getJavaMailProperties();
        properties.put("mail.smtp.auth", "true");
        properties.put("mail.smtp.starttls.enable", "true");
        properties.put("mail.smtp.starttls.required", "true");
        properties.put("mail.smtp.ssl.checkserveridentity", "true");
        return sender;
    }

    @Bean
    EmailDelivery emailDelivery(
            JavaMailSender sender,
            @Value("${finwatch.email.from}") String from,
            @Value("${finwatch.frontend-url}") String frontendUrl) {
        return new SmtpEmailDelivery(sender, from, frontendUrl);
    }

    private record SmtpEmailDelivery(JavaMailSender sender, String from, String frontendUrl)
            implements EmailDelivery {

        @Override
        public void sendVerification(String email, String token) {
            send(email, "Verify your FINWATCH email",
                    "Verify your email address: " + frontendUrl + "/verify-email?token=" + token);
        }

        @Override
        public void sendPasswordReset(String email, String token) {
            send(email, "Reset your FINWATCH password",
                    "Reset your password: " + frontendUrl + "/reset-password?token=" + token);
        }

        private void send(String email, String subject, String body) {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(email);
            message.setSubject(subject);
            message.setText(body);
            sender.send(message);
        }
    }
}
