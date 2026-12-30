package com.stockflow.notification.adapter.out.email;

import com.stockflow.notification.application.port.out.EmailSender;
import com.stockflow.notification.domain.model.Email;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

@Component
public class SmtpEmailSender implements EmailSender {
    private final JavaMailSender mail;
    private final InternetAddress sender;

    public SmtpEmailSender(JavaMailSender mail, @Value("${stockflow.email.sender}") String sender) throws Exception {
        this.mail = mail;
        this.sender = new InternetAddress(sender, true);
    }

    @Override
    public void send(Email email) throws EmailNotSentException {
        try {
            var message = mail.createMimeMessage();
            var content = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
            content.setFrom(sender);
            content.setTo(new InternetAddress(email.recipient(), true));
            content.setSubject(email.subject());
            content.setText(email.body());
            message.setHeader("Message-ID", "<" + email.id() + "@stockflow>");
            mail.send(message);
        } catch (MailException | MessagingException exception) {
            if (!isAccepted(exception)) throw new EmailNotSentException(reason(exception));
        }
    }

    // Spring lists the unsent messages. There are none when only closing the connection failed.
    private static boolean isAccepted(Exception exception) {
        return exception instanceof MailSendException failure && failure.getFailedMessages().isEmpty();
    }

    // Servers repeat addresses in their answers, so only the kind of failure and the reply code are kept.
    private static String reason(Exception exception) {
        if (exception instanceof MailAuthenticationException) return "The SMTP server rejected the credentials";

        Throwable cause = exception instanceof MailSendException failure && failure.getMessageExceptions().length > 0
                ? failure.getMessageExceptions()[0] : exception;
        String kind = cause.getClass().getSimpleName();
        for (; cause != null; cause = cause.getCause()) {
            int code = switch (cause) {
                case SMTPAddressFailedException rejected -> rejected.getReturnCode();
                case SMTPSenderFailedException rejected -> rejected.getReturnCode();
                case SMTPSendFailedException rejected -> rejected.getReturnCode();
                default -> 0;
            };
            if (code > 0) return "The SMTP server answered with code " + code;
            if (cause instanceof SocketTimeoutException) return "The SMTP server did not answer in time";
        }
        return "The email could not be sent (" + kind + ")";
    }
}
