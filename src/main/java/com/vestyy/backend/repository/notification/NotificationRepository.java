package com.vestyy.backend.repository.notification;

import com.vestio.common.entity.Notification;
import com.vestio.common.entity.enums.NotificationType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, UUID> {
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Notification n WHERE n.userId = :userId AND n.type = OFFER_SENT AND"
            + " n.listingId IN (SELECT l.id FROM Listing l WHERE l.store.id = :storeId)")
    int deleteStoreTeamNotifications(@Param("userId") UUID userId, @Param("storeId") UUID storeId);

    Page<Notification> findByUserId(UUID userId, Pageable pageable);

    Page<Notification> findByUserIdAndReadAtIsNull(UUID userId, Pageable pageable);

    long countByUserIdAndReadAtIsNull(UUID userId);

    interface UnreadOffer {
        UUID getId();

        Map<String, Object> getPayload();
    }

    @Query("SELECT n.id AS id, n.payload AS payload FROM Notification n"
            + " WHERE n.userId = :userId AND n.readAt IS NULL AND n.type = :type")
    List<UnreadOffer> findUnreadOffers(@Param("userId") UUID userId, @Param("type") NotificationType type);

    Optional<Notification> findByIdAndUserId(UUID id, UUID userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Notification n SET n.readAt = :readAt WHERE n.id = :id AND n.userId = :userId"
            + " AND n.readAt IS NULL")
    int markRead(@Param("id") UUID id, @Param("userId") UUID userId, @Param("readAt") Instant readAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Notification n SET n.readAt = :readAt WHERE n.userId = :userId AND n.readAt IS"
            + " NULL AND n.createdAt <= :readAt")
    int markAllRead(@Param("userId") UUID userId, @Param("readAt") Instant readAt);
}
