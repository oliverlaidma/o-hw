package com.example.homework.notification.exception;

public final class CircuitBreakerOpenException extends RuntimeException {

    public CircuitBreakerOpenException() {
        super("Circuit breaker OPEN via database state.");
    }
}
