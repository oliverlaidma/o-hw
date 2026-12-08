package com.example.homework.notification;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.example.homework.notification.exception.RecipientBlockedException;
import com.example.homework.notification.exception.RecipientRateLimitedException;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;

@Service
public class NotificationEngine implements InitializingBean {

  private static final int RECENT_ATTEMPT_LIMIT = 3;
  private static final Map<String, INotificationHandler> REGISTRY = new HashMap<>();

  private final NotificationRepository repository;

  public NotificationEngine(NotificationRepository repository) {
    this.repository = repository;
  }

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

    long id = repository.openDispatch(safeType, safeRecipient, safePayload);

    if (repository.getFailureCountFromDatabase() >= 3) {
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
      repository.resetDatabaseFailures(id);
      return repository.getDispatchById(id);
    } catch (Exception e) {
      repository.recordDatabaseFailure(id, safeRecipient, e.getMessage());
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