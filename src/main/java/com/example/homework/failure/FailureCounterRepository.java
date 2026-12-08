package com.example.homework.failure;

import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class FailureCounterRepository {

    private final JdbcTemplate jdbcTemplate;

    public int getConsecutiveFailureCount(String counterName) {
        Integer count = jdbcTemplate.queryForObject(
                "select consecutive_failure_count from failure_counter where counter_name = ?",
                Integer.class,
                counterName);
        return Objects.requireNonNull(count, "Failure counter must have a count");
    }

    @Transactional
    public int incrementConsecutiveFailureCount(String counterName) {
        jdbcTemplate.update(
                "update failure_counter set consecutive_failure_count = consecutive_failure_count + 1 where counter_name = ?",
                counterName);
        return getConsecutiveFailureCount(counterName);
    }

    public void resetConsecutiveFailureCount(String counterName) {
        int updatedRows = jdbcTemplate.update(
                "update failure_counter set consecutive_failure_count = 0 where counter_name = ?",
                counterName);
        if (updatedRows != 1) {
            throw new IllegalStateException("Failure counter " + counterName + " is missing");
        }
    }
}
