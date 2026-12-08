package com.example.homework.notification;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class NotificationRequest {

    private String type;
    private String recipient;
    private String payload;
}
