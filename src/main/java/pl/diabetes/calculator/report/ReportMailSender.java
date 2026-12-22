package pl.diabetes.calculator.report;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Sends the report as HTML with the chart inline ({@code cid:profile}) through {@code spring.mail} (Gmail SMTP with an
 * app password from the environment).
 */
@Component
@RequiredArgsConstructor
public class ReportMailSender {

    public static final String CHART_CID = "profile";

    private final JavaMailSender mailSender;
    private final ReportProperties properties;
    @Value("${spring.mail.username:}")
    private String mailUsername;

    /** What is missing for sending, or null when the mail can go out. Checked before the paid AI call. */
    public String missingConfiguration() {
        if (properties.getMailTo() == null || properties.getMailTo()
                                                        .isBlank()) {
            return "report.mail-to (REPORT_MAIL_TO) nie jest ustawiony";
        }
        if (mailUsername == null || mailUsername.isBlank()) {
            return "spring.mail.username (REPORT_MAIL_USERNAME) nie jest ustawiony";
        }
        return null;
    }

    /**
     * {@link #missingConfiguration()} plus a login to the SMTP server, so a wrong password is found before the paid AI
     * call. Null when the mail can go out.
     */
    public String deliveryProblem() {
        String missing = missingConfiguration();
        if (missing != null) {
            return missing;
        }
        if (mailSender instanceof JavaMailSenderImpl impl) {
            try {
                impl.testConnection();
            } catch (MessagingException e) {
                return "logowanie do serwera poczty nie powiodło się: " + e.getMessage();
            }
        }
        return null;
    }

    /** @param chartPng inline image {@code cid:profile}; null = mail without an image */
    public void send(String subject, String html, byte[] chartPng) {
        String missing = missingConfiguration();
        if (missing != null) {
            throw new IllegalStateException(missing);
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_RELATED,
                                                             StandardCharsets.UTF_8.name());
            String from = properties.getMailFrom() == null || properties.getMailFrom()
                                                                        .isBlank() ? mailUsername
                    : properties.getMailFrom();
            if (from != null && !from.isBlank()) {
                helper.setFrom(from);
            }
            helper.setTo(properties.getMailTo()
                                   .split("\\s*,\\s*"));
            helper.setSubject(subject);
            helper.setText(html, true);
            if (chartPng != null) {
                helper.addInline(CHART_CID, new ByteArrayResource(chartPng), "image/png");
            }
            mailSender.send(message);
        } catch (MessagingException e) {
            throw new IllegalStateException("Nie udało się zbudować maila: " + e.getMessage(), e);
        }
    }
}
