package com.example.homework.notification;

import java.sql.Timestamp;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepository {

  private final JdbcTemplate jdbcTemplate;
  private final RowMapper<NotificationResponse> rowMapper = (rs, _) -> {
    NotificationResponse response = new NotificationResponse();
    response.setId(rs.getLong("id"));
    response.setType(rs.getString("notification_type"));
    response.setRecipient(rs.getString("recipient"));
    response.setPayload(rs.getString("payload"));
    response.setStatus(rs.getString("status"));
    response.setFailureCount(rs.getInt("failure_count_snapshot"));
    response.setDispatchCount(rs.getInt("dispatch_count"));
    response.setBlocked("Y".equals(rs.getString("blocked")) ? "Y" : "N");
    response.setMessage(rs.getString("status_message"));

    response.setCreatedAt(rs.getTimestamp("created_at"));
    response.setUpdatedAt(rs.getTimestamp("updated_at"));
    return response;
  };

  public NotificationRepository(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  public int countRecentAttempts(String recipient) {
    Integer recentCount = jdbcTemplate.queryForObject(
        "select count(*) "
            + "from notification_attempts "
            + "where recipient = ? "
            + "  and created_at >= dateadd('minute', -1, current_timestamp)",
        Integer.class,
        recipient);

    return recentCount == null ? 0 : recentCount;
  }

  public long createNotificationAttempt(
      String type, String recipient, String payload, int failureCountSnapshot) {
    final long id = getNextId();
    final int nextDispatchCount = getTotalDispatches() + 1;
    final String blocked = (recipient != null && recipient.toLowerCase().contains("blocked")) ? "Y" : "N";
    final Timestamp now = new Timestamp(System.currentTimeMillis());

    jdbcTemplate.update(
        "insert into notification_attempts(id, notification_type, recipient, payload, status, failure_count_snapshot, "
            + "dispatch_count, blocked, status_message, created_at, updated_at) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            id,
        type,
        recipient,
        payload,
        "N",
        failureCountSnapshot,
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

  public void markAsFailed(long id, String recipient, String error, int failureCountSnapshot) {
    updateAttemptOutcome(id, "E", failureCountSnapshot, shorten(error));
    System.out.println("[DB AUDIT] Inserted failure record for " + recipient + ": " + error);
  }

  public void markAsSent(long id) {
    updateAttemptOutcome(id, "S", 0, "SENT");
  }

  private void updateAttemptOutcome(long id, String status, int failureCountSnapshot, String message) {
    int updatedRows = jdbcTemplate.update(
        "update notification_attempts set status = ?, failure_count_snapshot = ?, status_message = ?, "
            + "updated_at = ? where id = ?",
        status,
        failureCountSnapshot,
        message,
        new Timestamp(System.currentTimeMillis()),
        id);
    if (updatedRows != 1) {
      throw new IllegalStateException("Notification attempt " + id + " is missing");
    }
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
