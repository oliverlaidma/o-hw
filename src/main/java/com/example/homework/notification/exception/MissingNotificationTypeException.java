package com.example.homework.notification.exception;

public final class MissingNotificationTypeException extends RuntimeException {

    public MissingNotificationTypeException() {
        super("Notification type is required.");
    }
}
