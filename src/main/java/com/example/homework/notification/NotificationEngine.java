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

    private static final int RECENT_ATTEMPT_LIMIT = 3;
    private static final int CIRCUIT_BREAKER_FAILURE_LIMIT = 3;
    private static final Map<String, INotificationHandler> REGISTRY = Map.of(
            "EMAIL", new EmailHandler(),
            "SMS", new SmsHandler(),
            "PUSH", new PushHandler());

    private final NotificationRepository repository;
    private final RecipientBlacklistRepository recipientBlacklistRepository;
    private final FailureCounterRepository failureCounterRepository;
    private final TransactionTemplate transactionTemplate;

    public synchronized NotificationResponse processNotification(String type, String recipient, String payload)
            throws Exception {

        String safeType = type != null ? type.trim().toUpperCase(Locale.ROOT) : "";
        String safeRecipient = recipient != null ? recipient.trim() : null;
        String safePayload = payload != null ? payload : "";

        if (safeRecipient == null || safeRecipient.isEmpty()) {
            throw new MissingRecipientException();
        }

        if (safeType.isEmpty()) {
            throw new MissingNotificationTypeException();
        }

        INotificationHandler handler = REGISTRY.get(safeType);
        if (handler == null) {
            throw new UnsupportedNotificationTypeException(safeType);
        }

        if (recipientBlacklistRepository.isBlocked(safeRecipient, safeType)) {
            throw new RecipientBlockedException();
        }

        if (repository.countRecentAttempts(safeRecipient) >= RECENT_ATTEMPT_LIMIT) {
            throw new RecipientRateLimitedException();
        }

        String counterName = "NOTIFICATION_" + safeType;
        int consecutiveFailureCount = failureCounterRepository.getConsecutiveFailureCount(counterName);
        long id = repository.createNotificationAttempt(safeType, safeRecipient, safePayload, consecutiveFailureCount);

        // Once open, the circuit stays open until the count is reset externally or the app restarts.
        // Automatic recovery was outside the assignment requirements.
        if (consecutiveFailureCount >= CIRCUIT_BREAKER_FAILURE_LIMIT) {
            CircuitBreakerOpenException exception = new CircuitBreakerOpenException();
            repository.markAsSkipped(id, exception.getMessage());
            log.info("Notification attempt id={} channel={} outcome={}", id, safeType, NotificationStatus.SKIPPED);
            throw exception;
        }

        try {
            handler.execute(safeRecipient, safePayload);
        } catch (Exception e) {
            transactionTemplate.executeWithoutResult(_ -> {
                int failureCountSnapshot = failureCounterRepository.incrementConsecutiveFailureCount(counterName);
                repository.markAsFailed(id, e.getMessage(), failureCountSnapshot);
            });
            log.warn("Notification attempt id={} channel={} outcome={}", id, safeType, NotificationStatus.FAILED);
            throw e;
        }

        transactionTemplate.executeWithoutResult(_ -> {
            failureCounterRepository.resetConsecutiveFailureCount(counterName);
            repository.markAsSent(id);
        });
        log.info("Notification attempt id={} channel={} outcome={}", id, safeType, NotificationStatus.SENT);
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