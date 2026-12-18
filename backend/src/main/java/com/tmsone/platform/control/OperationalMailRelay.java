package com.tmsone.platform.control;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;
import static com.tmsone.platform.control.OperationalSmtpSettings.Security.STARTTLS;
import static com.tmsone.platform.control.OperationalSmtpSettings.Security.TLS;

@Component
final class OperationalMailRelay {
    private final OperationalSmtpSettings settings;

    OperationalMailRelay(OperationalSmtpSettings settings) {
        this.settings = settings;
    }

    private static JavaMailSenderImpl sender(OperationalSmtpSettings.Connection connection) {
        var relay = connection.relay();
        var sender = new JavaMailSenderImpl();
        sender.setHost(relay.host());
        sender.setPort(relay.port());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        var properties = sender.getJavaMailProperties();
        properties.setProperty("mail.smtp.auth", Boolean.toString(!relay.username().isBlank()));
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.ssl.enable", Boolean.toString(relay.security() == TLS));
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(relay.security() == STARTTLS));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(relay.security() == STARTTLS));
        properties.setProperty("mail.smtp.connectiontimeout", "4000");
        properties.setProperty("mail.smtp.timeout", "6000");
        properties.setProperty("mail.smtp.writetimeout", "6000");
        if (!relay.username().isBlank()) {
            sender.setUsername(relay.username());
            sender.setPassword(connection.password());
        }
        return sender;
    }

    boolean configured() {
        return settings.configured();
    }

    void send(String to, String subject, String body) {
        InternetAddress recipient = address(to);
        OperationalSmtpSettings.Connection connection;
        try {
            connection = settings.connection();
        } catch (IllegalStateException unavailable) {
            throw new MailPreparationException("Operational email credentials are unavailable");
        }
        if (connection == null || recipient == null) {
            throw new MailPreparationException("Operational email relay or address is unavailable");
        }
        var sender = sender(connection);
        var message = sender.createMimeMessage();
        try {
            message.setFrom(address(connection.relay().from()));
            message.setRecipients(jakarta.mail.Message.RecipientType.TO, new InternetAddress[]{recipient});
            message.setSubject(subject, StandardCharsets.UTF_8.name());
            message.setText(body, StandardCharsets.UTF_8.name());
        } catch (MessagingException error) {
            throw new MailPreparationException("Operational email could not be prepared", error);
        }
        sender.send(message);
    }

    static InternetAddress address(String input) {
        if (input == null || input.isBlank() || input.indexOf('\r') >= 0 || input.indexOf('\n') >= 0) return null;
        try {
            var address = new InternetAddress(input.strip(), true);
            address.validate();
            return !address.isGroup() && address.getAddress().contains("@") ? address : null;
        } catch (AddressException invalid) {
            return null;
        }
    }
}
