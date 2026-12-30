package com.stockflow.notification.application.port.out;

import com.stockflow.notification.domain.model.Email;

public interface EmailSender {
    /** Returns once the mail server accepted the email. */
    void send(Email email) throws EmailNotSentException;

    /** The message is stored and logged, so it never contains an address, content or credentials. */
    class EmailNotSentException extends Exception {
        public EmailNotSentException(String reason) {
            super(reason);
        }
    }
}
