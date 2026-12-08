package com.example.homework.notification;

interface NotificationHandler {

    void execute(String recipient, String payload) throws Exception;
}
