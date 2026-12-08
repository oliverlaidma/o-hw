package com.example.homework.notification.exception;

public final class NotificationDeliveryTimeoutException extends RuntimeException {

    public NotificationDeliveryTimeoutException() {
        super("SMTP Timeout");
    }
}
