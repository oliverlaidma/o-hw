package com.example.homework.notification;

import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

@Service
public class NotificationEngine implements InitializingBean {

  private static final Map<String, INotificationHandler> REGISTRY = new HashMap<>();

  private final NotificationDatabaseManager dbManager;

  public NotificationEngine(JdbcTemplate jdbcTemplate) {
    this.dbManager = new NotificationDatabaseManager(jdbcTemplate);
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

    if (dbManager.isUserBlacklistedOrRateLimited(safeRecipient)) {
      throw new RuntimeException("Business Rule Violation: User is blacklisted or rate-limited by DB policy.");
    }

    long id = dbManager.openDispatch(safeType, safeRecipient, safePayload);

    if (dbManager.getFailureCountFromDatabase() >= 3) {
      dbManager.markAsSkipped(id, "Circuit breaker OPEN via database state.");
      throw new RuntimeException("Circuit breaker OPEN via database state.");
    }

    INotificationHandler handler = REGISTRY.get(safeType);
    if (handler == null) {
      System.out.println("LOGGING TO DB: Unknown type attempted -> " + type);
      dbManager.recordUnsupportedType(id, safeType);
      throw new Exception("Unsupported type: " + type);
    }

    try {
      handler.execute(safeRecipient, safePayload);
      dbManager.resetDatabaseFailures(id);
      return dbManager.getDispatchById(id);
    } catch (Exception e) {
      dbManager.recordDatabaseFailure(id, safeRecipient, e.getMessage());
      throw e;
    }
  }

  public List<NotificationResponse> getHistory() {
    return dbManager.getHistory();
  }

  public NotificationResponse getLatestState() {
    return dbManager.getLatestState();
  }

  public static class NotificationDatabaseManager {

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<NotificationResponse> rowMapper = (rs, _) -> {
      NotificationResponse response = new NotificationResponse();
      response.setId(rs.getLong("id"));
      response.setType(rs.getString("notification_type"));
      response.setRecipient(rs.getString("recipient"));
      response.setPayload(rs.getString("payload"));
      response.setStatus(rs.getString("status"));
      response.setFailureCount(rs.getInt("consecutive_failure_count"));
      response.setDispatchCount(rs.getInt("dispatch_count"));
      response.setBlocked("Y".equals(rs.getString("blocked")) ? "Y" : "N");
      response.setMessage(rs.getString("status_message"));

      response.setCreatedAt(rs.getTimestamp("created_at"));
      response.setUpdatedAt(rs.getTimestamp("updated_at"));
      return response;
    };

    public NotificationDatabaseManager(JdbcTemplate jdbcTemplate) {
      this.jdbcTemplate = jdbcTemplate;
    }

    public boolean isUserBlacklistedOrRateLimited(String recipient) {
      if (recipient != null && recipient.toLowerCase().contains("blocked")) {
        return true;
      }

      Integer recentCount = jdbcTemplate.queryForObject(
          "select count(*) "
              + "from notification_attempts "
              + "where recipient = ? "
              + "  and created_at >= dateadd('minute', -1, current_timestamp)",
          Integer.class,
          recipient);

      return recentCount != null && recentCount >= 3;
    }

    public long openDispatch(final String type, final String recipient, final String payload) {
      final long id = getNextId();
      final int nextDispatchCount = getTotalDispatches() + 1;
      final int currentFailureCount = getFailureCountFromDatabase();
      final String blocked = (recipient != null && recipient.toLowerCase().contains("blocked")) ? "Y" : "N";
      final Timestamp now = new Timestamp(System.currentTimeMillis());

      jdbcTemplate.update(
          "insert into notification_attempts(id, notification_type, recipient, payload, status, consecutive_failure_count, "
              + "dispatch_count, blocked, status_message, created_at, updated_at) "
              + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
              id,
          type,
          recipient,
          payload,
          "N",
              currentFailureCount,
              nextDispatchCount,
          blocked,
          "START",
          now,
          now);

      return id;
    }

    private long getNextId() {
      Long maxId = jdbcTemplate.queryForObject(
          "select coalesce(max(id), 0) from notification_attempts",
          Long.class);
      return (maxId == null ? 0L : maxId) + 1L;
    }

    public int getFailureCountFromDatabase() {
      List<Integer> results = jdbcTemplate.query(
          "select consecutive_failure_count from notification_attempts order by id desc limit 1",
              (resultSet, _) -> resultSet.getInt(1));
      if (results.isEmpty()) {
        return 0;
      }
      return results.getFirst();
    }

    public void recordDatabaseFailure(long id, String recipient, String error) {
      int nextFailureCount = getFailureCountFromDatabase() + 1;
      jdbcTemplate.update(
          "update notification_attempts set status = ?, consecutive_failure_count = ?, status_message = ?, updated_at = ? where id = ?",
          "E",
              nextFailureCount,
          shorten(error),
          new Timestamp(System.currentTimeMillis()),
              id);
      System.out.println("[DB AUDIT] Inserted failure record for " + recipient + ": " + error);
    }

    public void resetDatabaseFailures(long id) {
      jdbcTemplate.update(
          "update notification_attempts set status = ?, consecutive_failure_count = ?, status_message = ?, updated_at = ? where id = ?",
          "S",
              0,
          "SENT",
          new Timestamp(System.currentTimeMillis()),
              id);
    }

    public void recordUnsupportedType(long id, String type) {
      jdbcTemplate.update(
          "update notification_attempts set status = ?, status_message = ?, updated_at = ? where id = ?",
          "U",
          shorten("Unsupported type: " + type),
          new Timestamp(System.currentTimeMillis()),
              id);
    }

    public void markAsSkipped(long id, String message) {
      jdbcTemplate.update(
          "update notification_attempts set status = ?, status_message = ?, updated_at = ? where id = ?",
          "R",
          shorten(message),
          new Timestamp(System.currentTimeMillis()),
              id);
    }

    public int getTotalDispatches() {
      Integer latestDispatchCount = jdbcTemplate.queryForObject(
          "select coalesce(max(dispatch_count), 0) from notification_attempts",
          Integer.class);
      if (latestDispatchCount == null) {
        return 0;
      }
      return latestDispatchCount;
    }

    public NotificationResponse getLatestState() {
      List<NotificationResponse> items = jdbcTemplate.query(
          "select * from notification_attempts order by id desc limit 1",
          rowMapper);
      if (items.isEmpty()) {
        return null;
      }
      return items.getFirst();
    }

    public NotificationResponse getDispatchById(long id) {
      return jdbcTemplate.queryForObject(
          "select * from notification_attempts where id = ?",
          rowMapper,
              id);
    }

    public List<NotificationResponse> getHistory() {
      return jdbcTemplate.query(
          "select * from notification_attempts order by id desc limit 20",
          rowMapper);
    }

    private String shorten(String value) {
      if (value == null) {
        return null;
      }
      if (value.length() <= 255) {
        return value;
      }
      return value.substring(0, 255);
    }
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