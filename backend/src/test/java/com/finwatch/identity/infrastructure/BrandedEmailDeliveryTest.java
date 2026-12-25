package com.finwatch.identity.infrastructure;

import com.finwatch.identity.application.EmailDelivery;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BrandedEmailDeliveryTest {
    private final CapturingSender sender = new CapturingSender();

    @Test
    void verificationEmailHasLogoCodeAndPlainTextAlternative() throws Exception {
        delivery("", "", "").sendVerification("person@example.test", "042917");

        assertThat(sender.sent.getSubject()).isEqualTo("Verify your FINWATCH email");
        assertThat(sender.sent.getFrom()[0].toString()).isEqualTo("FINWATCH <noreply@example.test>");
        assertThat(sender.sent.getAllRecipients()[0].toString()).isEqualTo("person@example.test");
        assertThat(body("text/plain")).contains("042917").contains("expires in 1 minute");
        assertThat(body("text/html"))
                .contains("042917")
                .contains("<span style=\"color:#bdbdbd;letter-spacing:-.42em;opacity:.99;text-shadow:2px 0 0 #050505,-2px 0 0 #050505,0 2px 0 #050505,0 -2px 0 #050505,2px 2px 0 #050505,2px -2px 0 #050505,-2px 2px 0 #050505,-2px -2px 0 #050505;\">F</span><span style=\"color:#c5ff45;\">W</span>")
                .doesNotContain("{{")
                .doesNotContain("Instagram", "Telegram", "Email us");
    }

    @Test
    void passwordResetEmailLinksToTheResetPage() throws Exception {
        delivery("", "", "").sendPasswordReset("person@example.test", "reset-token");

        String url = "https://app.example.test/reset-password?token=reset-token";
        assertThat(body("text/plain")).contains(url);
        assertThat(body("text/html")).contains("href=\"" + url + "\"").doesNotContain("{{");
    }

    @Test
    void everyEmailShowsFinwatchAsTheSenderAndKeepsTheConfiguredAddress() throws Exception {
        for (String configured : new String[] {
                "owner@example.test", "Private Person <owner@example.test>", "\"Person, Private\" <owner@example.test>"}) {
            EmailDelivery delivery = new SmtpEmailDeliveryConfiguration().emailDelivery(
                    sender, configured, "https://app.example.test", "", "", "");

            delivery.sendVerification("person@example.test", "042917");
            assertThat(sender.sent.getHeader("From")).containsExactly("FINWATCH <owner@example.test>");
            delivery.sendPasswordReset("person@example.test", "reset-token");
            assertThat(sender.sent.getHeader("From")).containsExactly("FINWATCH <owner@example.test>");
            assertThat(sender.sent.getFrom()).hasSize(1);
        }
    }

    @Test
    void configuredFooterLinksAreShown() throws Exception {
        delivery("https://instagram.example.test/a?x=1&y=2", "https://telegram.example.test/a", "help@example.test")
                .sendVerification("person@example.test", "042917");

        assertThat(body("text/html"))
                .contains("href=\"https://instagram.example.test/a?x=1&amp;y=2\"")
                .contains("href=\"https://telegram.example.test/a\"")
                .contains("href=\"mailto:help@example.test\"");
    }

    @Test
    void footerLinksMustUseHttps() {
        assertThatIllegalStateException()
                .isThrownBy(() -> delivery("javascript:alert(1)", "", ""))
                .withMessage("FINWATCH_INSTAGRAM_URL must start with https://");
    }

    @Test
    void smtpSettingsWireDeliveryWithConfiguredLinksAndKeepTheTransportSettings() {
        smtpContext().withPropertyValues("finwatch.email.links.telegram=https://telegram.example.test/a")
                .run(context -> {
                    assertThat(context).hasSingleBean(EmailDelivery.class);
                    JavaMailSenderImpl configured = context.getBean(JavaMailSenderImpl.class);
                    assertThat(configured.getHost()).isEqualTo("smtp.example.test");
                    assertThat(configured.getPort()).isEqualTo(465);
                    assertThat(configured.getJavaMailProperties())
                            .containsEntry("mail.smtp.auth", "true")
                            .containsEntry("mail.smtp.ssl.enable", "true");
                });
        smtpContext().withPropertyValues("finwatch.email.links.telegram=http://telegram.example.test/a")
                .run(context -> assertThat(context).hasFailed());
        smtpContext().withPropertyValues("finwatch.email.smtp.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(EmailDelivery.class));
    }

    @Test
    void sendingFailuresStayMailExceptionsSoTheServiceCanReportThem() {
        sender.failure = new MailAuthenticationException("rejected");
        assertThatThrownBy(() -> delivery("", "", "").sendVerification("person@example.test", "042917"))
                .isSameAs(sender.failure);

        sender.failure = null;
        assertThatThrownBy(() -> delivery("", "", "").sendVerification("not an address", "042917"))
                .isInstanceOf(MailException.class);
    }

    private static ApplicationContextRunner smtpContext() {
        return new ApplicationContextRunner()
                .withUserConfiguration(SmtpEmailDeliveryConfiguration.class)
                .withPropertyValues(
                        "finwatch.email.smtp.enabled=true",
                        "finwatch.email.smtp.tls-mode=IMPLICIT_TLS",
                        "finwatch.email.from=noreply@example.test",
                        "finwatch.frontend-url=https://app.example.test",
                        "SMTP_HOST=smtp.example.test",
                        "SMTP_PORT=465",
                        "SMTP_USERNAME=user@example.test",
                        "SMTP_PASSWORD=placeholder-password");
    }

    private EmailDelivery delivery(String instagram, String telegram, String contact) {
        return new SmtpEmailDeliveryConfiguration().emailDelivery(
                sender, "noreply@example.test", "https://app.example.test", instagram, telegram, contact);
    }

    private String body(String mimeType) throws Exception {
        sender.sent.saveChanges();
        return find(sender.sent, mimeType);
    }

    private static String find(Part part, String mimeType) throws Exception {
        if (part.isMimeType(mimeType)) return (String) part.getContent();
        if (part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart child = multipart.getBodyPart(i);
                String found = find(child, mimeType);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static final class CapturingSender extends JavaMailSenderImpl {
        private MimeMessage sent;
        private MailException failure;

        @Override
        protected void doSend(MimeMessage[] mimeMessages, Object[] originalMessages) {
            if (failure != null) throw failure;
            sent = mimeMessages[0];
        }
    }
}
