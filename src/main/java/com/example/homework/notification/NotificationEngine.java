package com.example.homework.notification;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.example.homework.failure.FailureCounterRepository;
import com.example.homework.notification.exception.CircuitBreakerOpenException;
import com.example.homework.notification.exception.MissingNotificationTypeException;
import com.example.homework.notification.exception.MissingRecipientException;
import com.example.homework.notification.exception.NotificationDeliveryTimeoutException;
import com.example.homework.notification.exception.RecipientBlockedException;
import com.example.homework.notification.exception.RecipientRateLimitedException;
import com.example.homework.notification.exception.RecipientTooLongException;
import com.example.homework.notification.exception.UnsupportedNotificationTypeException;
import com.example.homework.recipient.RecipientBlacklistRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationEngine {

    private static final int RECIPIENT_ATTEMPT_LIMIT = 3;
    private static final int RECIPIENT_RATE_LIMIT_WINDOW_MINUTES = 1;
    private static final int CIRCUIT_BREAKER_FAILURE_LIMIT = 3;
    private static final int MAX_RECIPIENT_LENGTH = 255;

    private final Object admissionLock = new Object();
    private final Map<NotificationChannel, INotificationHandler> handlers = Map.of(
            NotificationChannel.EMAIL, new EmailHandler(),
            NotificationChannel.SMS, new SmsHandler(),
            NotificationChannel.PUSH, new PushHandler());

    private final NotificationRepository repository;
    private final RecipientBlacklistRepository recipientBlacklistRepository;
    private final FailureCounterRepository failureCounterRepository;
    private final TransactionTemplate transactionTemplate;

    public NotificationResponse processNotification(String type, String recipient, String payload)
            throws Exception {

        String safeRecipient = recipient != null ? recipient.trim() : null;
        String safePayload = payload != null ? payload : "";

        if (safeRecipient == null || safeRecipient.isEmpty()) {
            throw new MissingRecipientException();
        }

        String recipientKey = normalizeRecipient(safeRecipient);
        if (recipientKey.length() > MAX_RECIPIENT_LENGTH) {
            throw new RecipientTooLongException(MAX_RECIPIENT_LENGTH);
        }

        NotificationChannel channel = parseChannel(type);
        INotificationHandler handler = handlers.get(channel);

        // A channel's deliveries finish in order so its consecutive failure count stays consistent.
        synchronized (handler) {
            return dispatch(channel, handler, recipientKey, safePayload);
        }
    }

    private static String normalizeRecipient(String recipient) {
        int separator = recipient.lastIndexOf('@');
        if (separator <= 0 || separator == recipient.length() - 1) {
            return recipient;
        }

        int domainStart = separator + 1;
        return recipient.substring(0, domainStart) + recipient.substring(domainStart).toLowerCase(Locale.ROOT);
    }

    private static NotificationChannel parseChannel(String type) {
        String normalized = type != null ? type.trim().toUpperCase(Locale.ROOT) : "";
        if (normalized.isEmpty()) {
            throw new MissingNotificationTypeException();
        }

        try {
            return NotificationChannel.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw new UnsupportedNotificationTypeException(normalized);
        }
    }

    private NotificationResponse dispatch(
            NotificationChannel channel, INotificationHandler handler, String recipient, String payload)
            throws Exception {
        if (recipientBlacklistRepository.isBlocked(recipient, channel.name())) {
            throw new RecipientBlockedException();
        }

        String counterName = "NOTIFICATION_" + channel.name();
        int consecutiveFailureCount = failureCounterRepository.getConsecutiveFailureCount(counterName);
        long id;
        // Reserve the recipient's quota before releasing the lock. Delivery runs outside this shared lock.
        synchronized (admissionLock) {
            if (repository.countRecentAttempts(recipient, RECIPIENT_RATE_LIMIT_WINDOW_MINUTES)
                    >= RECIPIENT_ATTEMPT_LIMIT) {
                throw new RecipientRateLimitedException();
            }

            // Once open, the circuit stays open until an external reset or an app restart.
            // Automatic recovery was outside the assignment requirements.
            if (consecutiveFailureCount >= CIRCUIT_BREAKER_FAILURE_LIMIT) {
                throw new CircuitBreakerOpenException();
            }

            id = repository.createNotificationAttempt(channel, recipient, payload, consecutiveFailureCount);
        }

        try {
            handler.execute(recipient, payload);
        } catch (Exception e) {
            transactionTemplate.executeWithoutResult(_ -> {
                int failureCountSnapshot = failureCounterRepository.incrementConsecutiveFailureCount(counterName);
                repository.markAsFailed(id, e.getMessage(), failureCountSnapshot);
            });
            log.warn("Notification attempt id={} channel={} outcome={}", id, channel, NotificationStatus.FAILED);
            throw e;
        }

        transactionTemplate.executeWithoutResult(_ -> {
            failureCounterRepository.resetConsecutiveFailureCount(counterName);
            repository.markAsSent(id);
        });
        log.info("Notification attempt id={} channel={} outcome={}", id, channel, NotificationStatus.SENT);
        return repository.getDispatchById(id);
    }

    public List<NotificationResponse> getHistory() {
        return repository.getHistory();
    }

    public NotificationResponse getLatestState() {
        return repository.getLatestState();
    }

    private interface INotificationHandler {
        void execute(String recipient, String payload) throws Exception;
    }

    private static class EmailHandler implements INotificationHandler {
        @Override
        public void execute(String recipient, String payload) throws Exception {
            if (recipient != null && recipient.contains("error")) {
                throw new NotificationDeliveryTimeoutException();
            }
        }
    }

    private static class SmsHandler implements INotificationHandler {
        @Override
        public void execute(String recipient, String payload) {
            // Simulate successful SMS delivery.
        }
    }

    private static class PushHandler implements INotificationHandler {
        @Override
        public void execute(String recipient, String payload) {
            // Simulate successful push delivery.
        }
    }
}