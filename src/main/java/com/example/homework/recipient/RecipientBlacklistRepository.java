package com.example.homework.recipient;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class RecipientBlacklistRepository {

    private final JdbcTemplate jdbcTemplate;

    public boolean isBlocked(String recipient, String channel) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "select exists (select 1 from blocked_recipients where recipient = ? and channel = ?)",
                Boolean.class,
                recipient,
                channel));
    }
}
