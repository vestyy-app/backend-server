package com.vestyy.backend.repository.chat;

import com.vestyy.backend.entity.chat.Chat;
import com.vestyy.backend.entity.chat.Message;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ChatRepository extends JpaRepository<Chat, UUID> {
    interface ChatSummary {
        Chat getChat();

        Message getLastMessage();

        UUID getListingCoverAssetKey();
    }

    @Query(
            value = """
                    SELECT c AS chat, m AS lastMessage, cover AS listingCoverAssetKey FROM Chat c
                    JOIN FETCH c.listing JOIN FETCH c.owner JOIN FETCH c.buyer
                    LEFT JOIN c.listing.assetKeys cover ON INDEX(cover) = 0
                    LEFT JOIN Message m ON m.chat = c AND NOT EXISTS (
                        SELECT newer.id FROM Message newer WHERE newer.chat = c
                        AND (newer.createdAt > m.createdAt OR (newer.createdAt = m.createdAt AND newer.id > m.id))
                    )
                    WHERE c.owner.id = :userId OR c.buyer.id = :userId
                    ORDER BY COALESCE(m.createdAt, c.createdAt) DESC, c.id DESC
                    """,
            countQuery = "SELECT COUNT(c) FROM Chat c WHERE c.owner.id = :userId OR c.buyer.id =" + " :userId")
    Page<ChatSummary> findForParticipant(@Param("userId") UUID userId, Pageable pageable);

    @Query("""
            SELECT c AS chat, m AS lastMessage, cover AS listingCoverAssetKey FROM Chat c
            JOIN FETCH c.listing JOIN FETCH c.owner JOIN FETCH c.buyer
            LEFT JOIN c.listing.assetKeys cover ON INDEX(cover) = 0
            LEFT JOIN Message m ON m.chat = c AND NOT EXISTS (
                SELECT newer.id FROM Message newer WHERE newer.chat = c
                AND (newer.createdAt > m.createdAt OR (newer.createdAt = m.createdAt AND newer.id > m.id))
            )
            WHERE c.id = :id AND (c.owner.id = :userId OR c.buyer.id = :userId)
            """)
    Optional<ChatSummary> findSummaryForParticipant(@Param("id") UUID id, @Param("userId") UUID userId);

    @EntityGraph(attributePaths = {"listing", "owner", "buyer"})
    @Query("SELECT c FROM Chat c WHERE c.id = :id AND (c.owner.id = :userId OR c.buyer.id =" + " :userId)")
    Optional<Chat> findByIdForParticipant(@Param("id") UUID id, @Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Chat c WHERE c.id = :id AND (c.owner.id = :userId OR c.buyer.id =" + " :userId)")
    Optional<Chat> findForMessage(@Param("id") UUID id, @Param("userId") UUID userId);

    @Query(
            value = """
                    SELECT c AS chat, m AS lastMessage, cover AS listingCoverAssetKey FROM Chat c
                    JOIN FETCH c.listing JOIN FETCH c.owner JOIN FETCH c.buyer
                    LEFT JOIN c.listing.assetKeys cover ON INDEX(cover) = 0
                    LEFT JOIN Message m ON m.chat = c AND NOT EXISTS (
                        SELECT newer.id FROM Message newer WHERE newer.chat = c
                        AND (newer.createdAt > m.createdAt OR (newer.createdAt = m.createdAt AND newer.id > m.id))
                    )
                    WHERE ((:storeId IS NULL AND (c.buyer.id = :userId OR (c.owner.id = :userId AND c.listing.store IS NULL))) OR (:storeId IS NOT NULL AND c.listing.store.id = :storeId))
                    ORDER BY COALESCE(m.createdAt, c.createdAt) DESC, c.id DESC
                    """,
            countQuery = "SELECT COUNT(c) FROM Chat c WHERE ((:storeId IS NULL AND (c.buyer.id = :userId"
                    + " OR (c.owner.id = :userId AND c.listing.store IS NULL))) OR (:storeId IS"
                    + " NOT NULL AND c.listing.store.id = :storeId))")
    Page<ChatSummary> findForParticipantInContext(
            @Param("userId") UUID userId, @Param("storeId") UUID storeId, Pageable pageable);

    @Query("""
            SELECT c AS chat, m AS lastMessage, cover AS listingCoverAssetKey FROM Chat c
            JOIN FETCH c.listing JOIN FETCH c.owner JOIN FETCH c.buyer
            LEFT JOIN c.listing.assetKeys cover ON INDEX(cover) = 0
            LEFT JOIN Message m ON m.chat = c AND NOT EXISTS (
                SELECT newer.id FROM Message newer WHERE newer.chat = c
                AND (newer.createdAt > m.createdAt OR (newer.createdAt = m.createdAt AND newer.id > m.id))
            )
            WHERE c.id = :id AND (((:storeId IS NULL AND (c.buyer.id = :userId OR (c.owner.id = :userId AND c.listing.store IS NULL))) OR (:storeId IS NOT NULL AND c.listing.store.id = :storeId)))
            """)
    Optional<ChatSummary> findSummaryForParticipantInContext(
            @Param("id") UUID id, @Param("userId") UUID userId, @Param("storeId") UUID storeId);

    @EntityGraph(attributePaths = {"listing", "owner", "buyer"})
    @Query("SELECT c FROM Chat c WHERE c.id = :id AND (((:storeId IS NULL AND (c.buyer.id ="
            + " :userId OR (c.owner.id = :userId AND c.listing.store IS NULL))) OR (:storeId IS"
            + " NOT NULL AND c.listing.store.id = :storeId)))")
    Optional<Chat> findByIdForParticipantInContext(
            @Param("id") UUID id, @Param("userId") UUID userId, @Param("storeId") UUID storeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Chat c WHERE c.id = :id AND (((:storeId IS NULL AND (c.buyer.id ="
            + " :userId OR (c.owner.id = :userId AND c.listing.store IS NULL))) OR (:storeId IS"
            + " NOT NULL AND c.listing.store.id = :storeId)))")
    Optional<Chat> findForMessageInContext(
            @Param("id") UUID id, @Param("userId") UUID userId, @Param("storeId") UUID storeId);

    Optional<Chat> findByOffer_Id(UUID offerId);
}
