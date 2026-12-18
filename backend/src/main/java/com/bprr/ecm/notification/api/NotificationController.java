package com.bprr.ecm.notification.api;

import com.bprr.ecm.common.api.PageResponse;
import com.bprr.ecm.notification.application.NotificationService;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
  private final NotificationService notifications;

  public NotificationController(NotificationService notifications) {
    this.notifications = notifications;
  }

  @GetMapping
  public PageResponse<NotificationService.NotificationView> list(@RequestParam(defaultValue = "false") boolean unread,
                                                                 @RequestParam(required = false) String cursor,
                                                                 @RequestParam(required = false) Integer limit) {
    return notifications.list(unread, cursor, limit);
  }

  @GetMapping("/unread-count")
  public Map<String, Long> unread() {
    return Map.of("count", notifications.unreadCount());
  }

  @PostMapping("/{id}/read")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void read(@PathVariable UUID id) {
    notifications.markRead(id);
  }

  @PostMapping("/read-all")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void readAll() {
    notifications.markAllRead();
  }
}
