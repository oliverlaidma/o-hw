package com.example.homework.notification;

import java.util.Map;

import com.example.homework.notification.exception.NotificationDeliveryTimeoutException;

final class NotificationHandlers {

    private NotificationHandlers() {
    }

    static Map<NotificationChannel, NotificationHandler> create() {
        return Map.of(
                NotificationChannel.EMAIL, new EmailHandler(),
                NotificationChannel.SMS, new SmsHandler(),
                NotificationChannel.PUSH, new PushHandler());
    }

    private static final class EmailHandler implements NotificationHandler {
        @Override
        public void execute(String recipient, String payload) {
            if (recipient != null && recipient.contains("error")) {
                throw new NotificationDeliveryTimeoutException();
            }
        }
    }

    private static final class SmsHandler implements NotificationHandler {
        @Override
        public void execute(String recipient, String payload) {
            // Simulate successful SMS delivery.
        }
    }

    private static final class PushHandler implements NotificationHandler {
        @Override
        public void execute(String recipient, String payload) {
            // Simulate successful push delivery.
        }
    }
}
