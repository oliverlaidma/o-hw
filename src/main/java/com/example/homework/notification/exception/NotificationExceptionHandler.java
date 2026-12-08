package com.example.homework.notification.exception;

import com.example.homework.notification.NotificationController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = NotificationController.class)
public class NotificationExceptionHandler {

    @ExceptionHandler({
            MissingRecipientException.class, MissingNotificationTypeException.class, RecipientTooLongException.class
    })
    ProblemDetail handleInvalidRequestField(RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(UnsupportedNotificationTypeException.class)
    ProblemDetail handleUnsupportedType(UnsupportedNotificationTypeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, exception.getMessage());
    }

    @ExceptionHandler(CircuitBreakerOpenException.class)
    ProblemDetail handleOpenCircuit() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Circuit breaker is open.");
    }

    @ExceptionHandler(NotificationDeliveryTimeoutException.class)
    ProblemDetail handleDeliveryTimeout(NotificationDeliveryTimeoutException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.GATEWAY_TIMEOUT, exception.getMessage());
    }

    @ExceptionHandler(RecipientBlockedException.class)
    ProblemDetail handleBlockedRecipient(RecipientBlockedException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, exception.getMessage());
    }

    @ExceptionHandler(RecipientRateLimitedException.class)
    ProblemDetail handleRateLimitedRecipient(RecipientRateLimitedException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
    }
}
