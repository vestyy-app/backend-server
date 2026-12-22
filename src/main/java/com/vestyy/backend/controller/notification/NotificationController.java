package com.vestyy.backend.controller.notification;

import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.notification.NotificationDto;
import com.vestyy.backend.dto.notification.NotificationUnreadCountDto;
import com.vestyy.backend.dto.notification.UnreadOfferNotificationDto;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.service.notification.NotificationService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@AuthRequired
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {
    private final NotificationService notificationService;

    @GetMapping
    public PaginatedResult<NotificationDto> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "false") boolean unreadOnly) {
        return notificationService.list(page, size, unreadOnly);
    }

    @GetMapping("/unread-count")
    public NotificationUnreadCountDto unreadCount() {
        return new NotificationUnreadCountDto(notificationService.unreadCount());
    }

    @GetMapping("/unread-offers")
    public List<UnreadOfferNotificationDto> unreadOffers() {
        return notificationService.unreadOffers();
    }

    @PutMapping("/{id}/read")
    public NotificationDto markRead(@PathVariable UUID id) {
        return notificationService.markRead(id);
    }

    @PutMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead() {
        notificationService.markAllRead();
    }
}
