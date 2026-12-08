package com.example.homework.notification;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class NotificationRepository {

    private final JdbcTemplate jdbcTemplate;

    private final RowMapper<NotificationResponse> rowMapper = (rs, _) -> {
        NotificationResponse response = new NotificationResponse();

        response.setId(rs.getLong("id"));
        response.setType(rs.getString("notification_type"));
        response.setRecipient(rs.getString("recipient"));
        response.setPayload(rs.getString("payload"));
        response.setStatus(NotificationStatus.valueOf(rs.getString("status")));
        response.setFailureCount(rs.getInt("failure_count_snapshot"));
        response.setMessage(rs.getString("status_message"));
        response.setCreatedAt(rs.getTimestamp("created_at"));
        response.setUpdatedAt(rs.getTimestamp("updated_at"));

        return response;
    };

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

    public long createNotificationAttempt(String type, String recipient, String payload, int failureCountSnapshot) {
        final Timestamp now = new Timestamp(System.currentTimeMillis());

        GeneratedKeyHolder generatedKey = new GeneratedKeyHolder();

        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "insert into notification_attempts(notification_type, recipient, payload, status, "
                            + "failure_count_snapshot, status_message, created_at, updated_at) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});

            statement.setString(1, type);
            statement.setString(2, recipient);
            statement.setString(3, payload);
            statement.setString(4, NotificationStatus.PENDING.name());
            statement.setInt(5, failureCountSnapshot);
            statement.setString(6, "START");
            statement.setTimestamp(7, now);
            statement.setTimestamp(8, now);

            return statement;
        }, generatedKey);

        Long id = generatedKey.getKeyAs(Long.class);
        if (id == null) {
            throw new IllegalStateException("Insert did not return a notification attempt ID");
        }

        return id;
    }

    public void markAsFailed(long id, String recipient, String error, int failureCountSnapshot) {
        updateAttemptOutcome(id, NotificationStatus.FAILED, failureCountSnapshot, shorten(error));
        System.out.println("[DB AUDIT] Inserted failure record for " + recipient + ": " + error);
    }

    public void markAsSent(long id) {
        updateAttemptOutcome(id, NotificationStatus.SENT, 0, "SENT");
    }

    private void updateAttemptOutcome(long id, NotificationStatus status, int failureCountSnapshot, String message) {
        int updatedRows = jdbcTemplate.update(
                "update notification_attempts set status = ?, failure_count_snapshot = ?, status_message = ?, "
                        + "updated_at = ? where id = ?",
                status.name(),
                failureCountSnapshot,
                message,
                new Timestamp(System.currentTimeMillis()),
                id);

        if (updatedRows != 1) {
            throw new IllegalStateException("Notification attempt " + id + " is missing");
        }
    }

    public void recordUnsupportedType(long id, String type) {
        updateAttemptStatus(id, NotificationStatus.UNSUPPORTED_TYPE, "Unsupported type: " + type);
    }

    public void markAsSkipped(long id, String message) {
        updateAttemptStatus(id, NotificationStatus.SKIPPED, message);
    }

    private void updateAttemptStatus(long id, NotificationStatus status, String message) {
        jdbcTemplate.update(
                "update notification_attempts set status = ?, status_message = ?, updated_at = ? where id = ?",
                status.name(),
                shorten(message),
                new Timestamp(System.currentTimeMillis()),
                id);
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
        return jdbcTemplate.queryForObject("select * from notification_attempts where id = ?", rowMapper, id);
    }

    public List<NotificationResponse> getHistory() {
        return jdbcTemplate.query("select * from notification_attempts order by id desc limit 20", rowMapper);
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
