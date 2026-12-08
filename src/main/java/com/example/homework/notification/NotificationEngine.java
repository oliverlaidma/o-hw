package com.example.homework.notification;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.example.homework.failure.FailureCounterRepository;
import com.example.homework.notification.exception.RecipientBlockedException;
import com.example.homework.notification.exception.RecipientRateLimitedException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class NotificationEngine implements InitializingBean {

    private static final int RECENT_ATTEMPT_LIMIT = 3;
    private static final int CIRCUIT_BREAKER_FAILURE_LIMIT = 3;
    private static final String NOTIFICATION_COUNTER_NAME = "NOTIFICATION";
    private static final Map<String, INotificationHandler> REGISTRY = new HashMap<>();

    private final NotificationRepository repository;
    private final FailureCounterRepository failureCounterRepository;
    private final TransactionTemplate transactionTemplate;

    @Override
    public void afterPropertiesSet() {
        REGISTRY.clear();
        REGISTRY.put("EMAIL", new EmailHandler());
        REGISTRY.put("SMS", new SmsHandler());
        REGISTRY.put("PUSH", new PushHandler());
    }

    public synchronized NotificationResponse processNotification(String type, String recipient, String payload)
            throws Exception {

        String safeType = type != null ? type.trim().toUpperCase() : "";
        String safeRecipient = recipient != null ? recipient.trim() : null;
        String safePayload = payload != null ? payload : "";

        if (safeRecipient == null || safeRecipient.isEmpty()) {
            throw new IllegalArgumentException("Recipient is mandatory.");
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
            repository.markAsSkipped(id, "Circuit breaker OPEN via database state.");
            throw new RuntimeException("Circuit breaker OPEN via database state.");
        }

        INotificationHandler handler = REGISTRY.get(safeType);
        if (handler == null) {
            System.out.println("LOGGING TO DB: Unknown type attempted -> " + type);
            repository.recordUnsupportedType(id, safeType);
            throw new Exception("Unsupported type: " + type);
        }

        try {
            handler.execute(safeRecipient, safePayload);
            transactionTemplate.executeWithoutResult(_ -> {
                failureCounterRepository.resetConsecutiveFailureCount(NOTIFICATION_COUNTER_NAME);
                repository.markAsSent(id);
            });
            return repository.getDispatchById(id);
        } catch (Exception e) {
            transactionTemplate.executeWithoutResult(_ -> {
                int failureCountSnapshot = failureCounterRepository.incrementConsecutiveFailureCount(NOTIFICATION_COUNTER_NAME);
                repository.markAsFailed(id, safeRecipient, e.getMessage(), failureCountSnapshot);
            });
            throw e;
        }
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
                throw new RuntimeException("SMTP Timeout");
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