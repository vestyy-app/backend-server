package com.vestyy.backend.repository.chat;

import com.vestyy.backend.dto.chat.ChatSummaryRow;
import com.vestyy.backend.entity.chat.Chat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ChatRepository extends JpaRepository<Chat, UUID> {
    String SUMMARY_SELECT = """
            SELECT NEW com.vestyy.backend.dto.chat.ChatSummaryRow(
                c.id, c.offer.id, l.id, l.title, cover,
                owner.id, owner.firstName, owner.lastName, buyer.id,
                buyer.firstName, buyer.lastName, buyer.profileImageKey, c.createdAt,
                shop.id, shop.shopName, m.id, sender.id, m.content, m.system, m.systemType, m.params, m.createdAt)
            FROM Chat c JOIN c.listing l JOIN c.owner owner JOIN c.buyer buyer
            LEFT JOIN l.store shop LEFT JOIN l.assetKeys cover ON INDEX(cover) = 0
            LEFT JOIN Message m ON m.chat = c AND NOT EXISTS (
                SELECT newer.id FROM Message newer WHERE newer.chat = c
                AND (newer.createdAt > m.createdAt OR (newer.createdAt = m.createdAt AND newer.id > m.id))
            )
            LEFT JOIN m.sender sender
            """;

    @EntityGraph(attributePaths = {"listing", "owner", "buyer"})
    @Query("SELECT c FROM Chat c WHERE c.id = :id AND (c.owner.id = :userId OR c.buyer.id =" + " :userId)")
    Optional<Chat> findByIdForParticipant(@Param("id") UUID id, @Param("userId") UUID userId);

    @Query(
            value = SUMMARY_SELECT + """
                    WHERE ((:storeId IS NULL AND (c.buyer.id = :userId OR (c.owner.id = :userId AND l.store IS NULL))) OR (:storeId IS NOT NULL AND shop.id = :storeId))
                    ORDER BY COALESCE(m.createdAt, c.createdAt) DESC, c.id DESC
                    """,
            countQuery = "SELECT COUNT(c) FROM Chat c WHERE ((:storeId IS NULL AND (c.buyer.id = :userId"
                    + " OR (c.owner.id = :userId AND c.listing.store IS NULL))) OR (:storeId IS"
                    + " NOT NULL AND c.listing.store.id = :storeId))")
    Page<ChatSummaryRow> findForParticipantInContext(
            @Param("userId") UUID userId, @Param("storeId") UUID storeId, Pageable pageable);

    @Query(SUMMARY_SELECT + """
            WHERE c.id = :id AND ((:storeId IS NULL AND (c.buyer.id = :userId OR (c.owner.id = :userId AND l.store IS NULL))) OR (:storeId IS NOT NULL AND shop.id = :storeId))
            """)
    Optional<ChatSummaryRow> findSummaryForParticipantInContext(
            @Param("id") UUID id, @Param("userId") UUID userId, @Param("storeId") UUID storeId);

    @EntityGraph(attributePaths = {"listing", "owner", "buyer"})
    @Query("SELECT c FROM Chat c WHERE c.id = :id AND (((:storeId IS NULL AND (c.buyer.id ="
            + " :userId OR (c.owner.id = :userId AND c.listing.store IS NULL))) OR (:storeId IS"
            + " NOT NULL AND c.listing.store.id = :storeId)))")
    Optional<Chat> findByIdForParticipantInContext(
            @Param("id") UUID id, @Param("userId") UUID userId, @Param("storeId") UUID storeId);

    Optional<Chat> findByOffer_Id(UUID offerId);
}
