package com.example.homework.notification;

import java.util.Locale;

import com.example.homework.notification.exception.MissingNotificationTypeException;
import com.example.homework.notification.exception.UnsupportedNotificationTypeException;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum NotificationChannel {
    EMAIL(3, 1, 3),
    SMS(3, 1, 3),
    PUSH(3, 1, 3);

    private final int recentAttemptLimit;
    private final int rateLimitWindowMinutes;
    private final int circuitBreakerFailureLimit;

    static NotificationChannel fromRequestType(String type) {
        String normalized = type != null ? type.trim().toUpperCase(Locale.ROOT) : "";
        if (normalized.isEmpty()) {
            throw new MissingNotificationTypeException();
        }

        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw new UnsupportedNotificationTypeException(normalized);
        }
    }
}
