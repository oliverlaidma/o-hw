package com.example.homework.notification.exception;

public final class UnsupportedNotificationTypeException extends RuntimeException {

    public UnsupportedNotificationTypeException(String type) {
        super("Unsupported type: " + type);
    }
}
