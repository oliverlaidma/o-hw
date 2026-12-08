package com.example.homework.notification.exception;

public final class RecipientRateLimitedException extends RuntimeException {

    public RecipientRateLimitedException() {
        super("Recipient is rate-limited.");
    }
}
