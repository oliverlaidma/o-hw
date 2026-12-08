package com.example.homework.notification;

import java.util.List;
import java.util.Map;

import com.example.homework.failure.FailureCounterRepository;
import com.example.homework.notification.exception.CircuitBreakerOpenException;
import com.example.homework.notification.exception.MissingNotificationTypeException;
import com.example.homework.notification.exception.MissingRecipientException;
import com.example.homework.notification.exception.NotificationDeliveryTimeoutException;
import com.example.homework.notification.exception.RecipientBlockedException;
import com.example.homework.notification.exception.RecipientRateLimitedException;
import com.example.homework.notification.exception.UnsupportedNotificationTypeException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class NotificationEngine {

    private static final int RECENT_ATTEMPT_LIMIT = 3;
    private static final int CIRCUIT_BREAKER_FAILURE_LIMIT = 3;
    private static final Map<String, INotificationHandler> REGISTRY = Map.of(
            "EMAIL", new EmailHandler(),
            "SMS", new SmsHandler(),
            "PUSH", new PushHandler());

    private final NotificationRepository repository;
    private final FailureCounterRepository failureCounterRepository;
    private final TransactionTemplate transactionTemplate;

    public synchronized NotificationResponse processNotification(String type, String recipient, String payload)
            throws Exception {

        String safeType = type != null ? type.trim().toUpperCase() : "";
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

        if (safeRecipient.toLowerCase().contains("blocked")) {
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
            throw exception;
        }

        try {
            handler.execute(safeRecipient, safePayload);
        } catch (Exception e) {
            transactionTemplate.executeWithoutResult(_ -> {
                int failureCountSnapshot = failureCounterRepository.incrementConsecutiveFailureCount(counterName);
                repository.markAsFailed(id, safeRecipient, e.getMessage(), failureCountSnapshot);
            });
            throw e;
        }

        transactionTemplate.executeWithoutResult(_ -> {
            failureCounterRepository.resetConsecutiveFailureCount(counterName);
            repository.markAsSent(id);
        });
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
            System.out.println("[EMAIL] " + recipient + " -> " + payload);
        }
    }

    private static class SmsHandler implements INotificationHandler {
        @Override
        public void execute(String recipient, String payload) {
            System.out.println("[SMS] " + recipient + " -> " + payload);
        }
    }

    private static class PushHandler implements INotificationHandler {
        @Override
        public void execute(String recipient, String payload) {
            System.out.println("[PUSH] " + recipient + " -> " + payload);
        }
    }
}