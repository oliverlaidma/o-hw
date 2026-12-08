package com.example.homework.notification;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
@RequiredArgsConstructor
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationEngine engine;

    @RequestMapping(value = "/send", method = RequestMethod.POST)
    @ResponseBody
    public NotificationResponse send(@RequestBody NotificationRequest request) throws Exception {
        return engine.processNotification(request.getType(), request.getRecipient(), request.getPayload());
    }

    @RequestMapping(value = "/history", method = RequestMethod.GET)
    @ResponseBody
    public List<NotificationResponse> history() {
        return engine.getHistory();
    }

    @RequestMapping(value = "/latest", method = RequestMethod.GET)
    @ResponseBody
    public NotificationResponse latest() {
        return engine.getLatestState();
    }
}