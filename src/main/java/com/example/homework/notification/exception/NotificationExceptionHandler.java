package com.example.homework.notification.exception;

import com.example.homework.notification.NotificationController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = NotificationController.class)
public class NotificationExceptionHandler {

    @ExceptionHandler(RecipientBlockedException.class)
    ProblemDetail handleBlockedRecipient(RecipientBlockedException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, exception.getMessage());
    }

    @ExceptionHandler(RecipientRateLimitedException.class)
    ProblemDetail handleRateLimitedRecipient(RecipientRateLimitedException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
    }
}
