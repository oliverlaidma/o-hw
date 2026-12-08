package com.example.homework.notification.exception;

public final class RecipientBlockedException extends RuntimeException {

    public RecipientBlockedException() {
        super("Recipient is blocked.");
    }
}
