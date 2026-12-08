package com.example.homework.notification.exception;

public final class RecipientTooLongException extends RuntimeException {

    public RecipientTooLongException(int maxLength) {
        super("Recipient must be at most " + maxLength + " characters.");
    }
}
