package com.example.homework.notification;

import java.sql.Timestamp;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class NotificationResponse {

  private long id;
  private String type;
  private String recipient;
  private String payload;
  private String status;
  private int failureCount;
  private int dispatchCount;
  private String blocked;
  private String message;
  private Timestamp createdAt;
  private Timestamp updatedAt;
}
