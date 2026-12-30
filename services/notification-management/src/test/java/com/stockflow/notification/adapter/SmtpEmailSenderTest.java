package com.stockflow.notification.adapter;

import com.stockflow.notification.adapter.out.email.SmtpEmailSender;
import com.stockflow.notification.application.port.out.EmailSender.EmailNotSentException;
import com.stockflow.notification.domain.model.Email;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** How failures of the SMTP server are classified, with a server that fails on demand. */
class SmtpEmailSenderTest {
    private static final String RECIPIENT = "private@example.com";
    private static final Email EMAIL = new Email(UUID.randomUUID(), RECIPIENT, "Subject", "Body");

    private final Map<String, String> answers = new ConcurrentHashMap<>(Map.of(
            "EHLO", "250 test", "RSET", "250 ok", "MAIL", "250 ok", "RCPT", "250 ok", "DATA", "354 go", ".", "250 queued"));
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final JavaMailSenderImpl mail = new JavaMailSenderImpl();
    private ServerSocket server;

    @BeforeEach
    void start() throws IOException {
        server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try (var client = server.accept()) {
                    serve(client);
                } catch (IOException exception) {
                    // The client or the test ended the connection.
                }
            }
        });
        mail.setHost("127.0.0.1");
        mail.setPort(server.getLocalPort());
        mail.getJavaMailProperties().put("mail.smtp.timeout", "500");
        mail.getJavaMailProperties().put("mail.smtp.connectiontimeout", "500");
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    private void serve(Socket client) throws IOException {
        var input = new BufferedReader(new InputStreamReader(client.getInputStream()));
        reply(client, "220 test");
        boolean content = false;
        for (String line = input.readLine(); line != null; line = input.readLine()) {
            received.add(line);
            if (content && !line.equals(".")) continue;
            String command = line.split(" ")[0];
            content = command.equals("DATA");
            String answer = answers.get(command);
            // Without an answer the client waits until its timeout.
            if (answer != null) reply(client, answer);
        }
    }

    private static void reply(Socket client, String line) throws IOException {
        client.getOutputStream().write((line + "\r\n").getBytes());
    }

    private void send() throws Exception {
        new SmtpEmailSender(mail, "sender@example.com").send(EMAIL);
    }

    private void assertFailure(String reason) {
        assertThatThrownBy(this::send).isInstanceOf(EmailNotSentException.class).hasMessage(reason).hasNoCause();
    }

    @Test
    void anEmailIsSentOnceTheServerAcceptsIt() throws Exception {
        // The server never answers QUIT, which by default is waited for and reported as a failure.
        send();
        assertThat(received).contains("Message-ID: <" + EMAIL.id() + "@stockflow>", "To: " + RECIPIENT);
    }

    @Test
    void keepsOnlyTheReplyCodeOfARejection() {
        answers.put("RCPT", "550 5.1.1 <" + RECIPIENT + ">: Recipient address rejected");
        assertFailure("The SMTP server answered with code 550");
        answers.put("MAIL", "451 4.3.0 <sender@example.com>: Try later");
        assertFailure("The SMTP server answered with code 451");
        answers.put("MAIL", "250 ok");
        answers.put("RCPT", "250 ok");
        answers.put(".", "554 5.7.1 Rejected for " + RECIPIENT);
        assertFailure("The SMTP server answered with code 554");
    }

    @Test
    void doesNotWaitForeverForAnAnswer() {
        answers.remove("DATA");
        assertFailure("The SMTP server did not answer in time");
    }

    @Test
    void reportsAnUnreachableServer() throws Exception {
        server.close();
        assertFailure("The email could not be sent (MailConnectException)");
        mail.setHost("smtp.invalid");
        assertFailure("The email could not be sent (MailConnectException)");
    }

    @Test
    void reportsRejectedCredentialsWithoutThem() {
        answers.put("EHLO", "250-test\r\n250 AUTH PLAIN");
        answers.put("AUTH", "535 5.7.8 Rejected private-user");
        mail.setUsername("private-user");
        mail.setPassword("private-password");
        assertFailure("The SMTP server rejected the credentials");
    }

    @Test
    void neverSendsCredentialsWithoutTheRequiredEncryption() {
        mail.setUsername("private-user");
        mail.setPassword("private-password");
        mail.getJavaMailProperties().put("mail.smtp.starttls.enable", "true");
        mail.getJavaMailProperties().put("mail.smtp.starttls.required", "true");
        answers.put("EHLO", "250-test\r\n250 AUTH PLAIN");
        assertThatThrownBy(this::send).isInstanceOf(EmailNotSentException.class);
        assertThat(received).noneMatch(line -> line.startsWith("AUTH") || line.startsWith("MAIL"));
    }

    @Test
    void refusesAnInvalidSenderAtStartup() {
        assertThatThrownBy(() -> new SmtpEmailSender(mail, "not an address"));
    }
}
