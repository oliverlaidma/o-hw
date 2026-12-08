package com.example.homework.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class RecipientBlacklistRepository {

    private final JdbcTemplate jdbcTemplate;

    public boolean isBlocked(String recipient) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "select exists (select 1 from blocked_recipients where recipient = ?)",
                Boolean.class,
                recipient));
    }
}
