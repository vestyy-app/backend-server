package com.vestyy.backend.service.notification;

import com.vestio.common.entity.Notification;
import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestio.common.event.payload.ListingNotificationPayload;
import com.vestio.common.event.payload.NotificationPayload;
import com.vestio.common.publisher.AppSyncEventsPublisher;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.notification.NotificationDto;
import com.vestyy.backend.dto.notification.UnreadOfferNotificationDto;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.common.PaginationMapper;
import com.vestyy.backend.repository.notification.NotificationRepository;
import com.vestyy.backend.security.auth.UserContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final ObjectMapper objectMapper;
    private final AppSyncEventsPublisher publisher;
    private final UserContext userContext;

    /**
     * Persists and flushes a notification, then waits for its realtime dispatch without a listing
     * association. Dispatch failure propagates to the caller so the enclosing transaction can roll
     * back.
     *
     * @param userId recipient user ID
     * @param type notification type
     * @param payload non-null typed notification payload
     * @return persisted notification
     * @throws NullPointerException if the payload is null
     */
    @Transactional
    public Notification notifyUser(UUID userId, NotificationType type, NotificationPayload payload) {
        return notifyUser(userId, type, payload, null);
    }

    /**
     * Persists and flushes a notification, then waits for its realtime dispatch with an optional
     * listing association. Dispatch failure propagates to the caller so the enclosing transaction
     * can roll back.
     *
     * @param userId recipient user ID
     * @param type notification type
     * @param payload non-null typed notification payload
     * @param listingId related listing ID, or null
     * @return persisted notification
     * @throws NullPointerException if the payload is null
     */
    @Transactional
    public Notification notifyUser(UUID userId, NotificationType type, NotificationPayload payload, UUID listingId) {
        Notification notification = Notification.builder()
                .userId(userId)
                .type(type)
                .payload(Objects.requireNonNull(payload, "Notification payload is required")
                        .toMap(objectMapper))
                .listingId(listingId)
                .build();
        Notification saved = notificationRepository.saveAndFlush(notification);
        publisher.dispatchNotificationEvent(saved).join();
        return saved;
    }

    /**
     * Persists and dispatches a LISTING_CREATED notification for the publisher.
     *
     * @param userId publisher user ID
     * @param listingTitle title captured in the notification
     * @param listingId created listing ID
     * @return persisted notification
     */
    @Transactional
    public Notification notifyUserListingCreated(UUID userId, String listingTitle, UUID listingId) {
        NotificationPayload payload = new ListingNotificationPayload(listingTitle);
        return notifyUser(userId, NotificationType.LISTING_CREATED, payload, listingId);
    }

    /**
     * Returns the current user's notification history, newest first.
     *
     * @param page zero-based page index; must be non-negative
     * @param size maximum items per page; must be positive
     * @param unreadOnly whether to include only notifications without a read timestamp
     * @return notification DTOs and pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<NotificationDto> list(int page, int size, boolean unreadOnly) {
        UUID userId = userContext.getCurrentUser().getId();
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Page<Notification> notifications = unreadOnly
                ? notificationRepository.findByUserIdAndReadAtIsNull(userId, pageable)
                : notificationRepository.findByUserId(userId, pageable);
        return PaginationMapper.from(notifications.map(NotificationDto::from));
    }

    /**
     * Counts unread notifications belonging to the current user.
     *
     * @return number of notifications without a read timestamp
     */
    @Transactional(readOnly = true)
    public long unreadCount() {
        return notificationRepository.countByUserIdAndReadAtIsNull(
                userContext.getCurrentUser().getId());
    }

    /** Returns unread incoming-offer references without loading unrelated notification history. */
    @Transactional(readOnly = true)
    public List<UnreadOfferNotificationDto> unreadOffers() {
        return notificationRepository
                .findUnreadOffers(userContext.getCurrentUser().getId(), NotificationType.OFFER_SENT)
                .stream()
                .map(notification -> new UnreadOfferNotificationDto(
                        notification.getId(),
                        notification.getPayload().get("offerId") instanceof String offerId ? offerId : null))
                .toList();
    }

    /**
     * Marks a notification belonging to the current user as read. Preserves an existing read
     * timestamp.
     *
     * @param id notification ID
     * @return notification with its read timestamp
     * @throws ResourceNotFoundException if the notification does not exist or belongs to another
     *     user
     */
    @Transactional
    public NotificationDto markRead(UUID id) {
        UUID userId = userContext.getCurrentUser().getId();
        notificationRepository.markRead(id, userId, Instant.now());
        return notificationRepository
                .findByIdAndUserId(id, userId)
                .map(NotificationDto::from)
                .orElseThrow(() ->
                        new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Notification not found"));
    }

    /** Marks all currently unread notifications of the current user as read. */
    @Transactional
    public void markAllRead() {
        notificationRepository.markAllRead(userContext.getCurrentUser().getId(), Instant.now());
    }
}
