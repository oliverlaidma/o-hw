package com.example.homework.notification.exception;

public final class MissingRecipientException extends RuntimeException {

    public MissingRecipientException() {
        super("Recipient is mandatory.");
    }
}
