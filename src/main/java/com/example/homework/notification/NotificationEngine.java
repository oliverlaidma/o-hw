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
    private static final String NOTIFICATION_COUNTER_NAME = "NOTIFICATION";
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

        if (safeRecipient.toLowerCase().contains("blocked")) {
            throw new RecipientBlockedException();
        }

        if (repository.countRecentAttempts(safeRecipient) >= RECENT_ATTEMPT_LIMIT) {
            throw new RecipientRateLimitedException();
        }

        int consecutiveFailureCount = failureCounterRepository.getConsecutiveFailureCount(NOTIFICATION_COUNTER_NAME);
        long id = repository.createNotificationAttempt(safeType, safeRecipient, safePayload, consecutiveFailureCount);

        if (consecutiveFailureCount >= CIRCUIT_BREAKER_FAILURE_LIMIT) {
            CircuitBreakerOpenException exception = new CircuitBreakerOpenException();
            repository.markAsSkipped(id, exception.getMessage());
            throw exception;
        }

        INotificationHandler handler = REGISTRY.get(safeType);
        if (handler == null) {
            System.out.println("LOGGING TO DB: Unknown type attempted -> " + type);
            repository.recordUnsupportedType(id, safeType);
            if (safeType.isEmpty()) {
                throw new MissingNotificationTypeException();
            }
            throw new UnsupportedNotificationTypeException(safeType);
        }

        try {
            handler.execute(safeRecipient, safePayload);
        } catch (Exception e) {
            transactionTemplate.executeWithoutResult(_ -> {
                int failureCountSnapshot = failureCounterRepository.incrementConsecutiveFailureCount(NOTIFICATION_COUNTER_NAME);
                repository.markAsFailed(id, safeRecipient, e.getMessage(), failureCountSnapshot);
            });
            throw e;
        }

        transactionTemplate.executeWithoutResult(_ -> {
            failureCounterRepository.resetConsecutiveFailureCount(NOTIFICATION_COUNTER_NAME);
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