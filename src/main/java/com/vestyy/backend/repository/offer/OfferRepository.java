package com.vestyy.backend.repository.offer;

import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.OfferStatus;
import com.vestyy.backend.dto.offer.OfferSummaryDto;
import com.vestyy.backend.entity.offer.Offer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OfferRepository extends JpaRepository<Offer, UUID> {
    boolean existsByUserIdAndListingIdAndStatusIn(UUID userId, UUID listingId, List<OfferStatus> statuses);

    List<Offer> findByListingId(UUID listingId);

    Optional<Offer> findByIdAndListingId(UUID id, UUID listingId);

    String SUMMARY_SELECT = """
            SELECT NEW com.vestyy.backend.dto.offer.OfferSummaryDto(
                o.id, buyer.id, l.id, o.price, o.deliveryTypes, o.message, o.status, o.createdAt,
                l.title, l.status, cover, buyer.firstName, buyer.lastName, buyer.profileImageKey)
            FROM Offer o JOIN o.listing l JOIN o.user buyer
            LEFT JOIN l.assetKeys cover ON INDEX(cover) = 0
            """;

    @Query(
            value = SUMMARY_SELECT + " WHERE buyer.id = :userId ORDER BY o.createdAt DESC, o.id DESC",
            countQuery = "SELECT COUNT(o) FROM Offer o WHERE o.user.id = :userId")
    Page<OfferSummaryDto> findSentSummaries(@Param("userId") UUID userId, Pageable pageable);

    @Query(
            value = SUMMARY_SELECT + " WHERE l.store.id = :storeId ORDER BY o.createdAt DESC, o.id DESC",
            countQuery = "SELECT COUNT(o) FROM Offer o WHERE o.listing.store.id = :storeId")
    Page<OfferSummaryDto> findStoreReceivedSummaries(@Param("storeId") UUID storeId, Pageable pageable);

    @Query(
            value = SUMMARY_SELECT
                    + " WHERE l.user.id = :userId AND l.store IS NULL ORDER BY o.createdAt DESC, o.id DESC",
            countQuery = "SELECT COUNT(o) FROM Offer o WHERE o.listing.user.id = :userId AND o.listing.store IS NULL")
    Page<OfferSummaryDto> findPersonalReceivedSummaries(@Param("userId") UUID userId, Pageable pageable);

    interface ListingDeliveryType {
        UUID getListingId();

        ContactType getContactType();
    }

    @Query("SELECT l.id AS listingId, contactType AS contactType FROM Listing l JOIN l.contactTypes contactType"
            + " WHERE l.id IN :ids")
    List<ListingDeliveryType> findListingDeliveryTypes(@Param("ids") List<UUID> ids);

    /**
     * Lists distinct offer senders for a listing with the supplied statuses, excluding supplied
     * IDs, in ascending UUID order for deterministic sold-notification delivery.
     *
     * @param listingId sold listing ID
     * @param statuses offer statuses that qualify
     * @param excludedUserIds user IDs excluded from delivery
     * @param pageable result limit
     * @return distinct recipient user IDs
     */
    @Query("SELECT DISTINCT o.user.id FROM Offer o WHERE o.listing.id = :listingId"
            + " AND o.status IN :statuses AND o.user.id NOT IN :excludedUserIds"
            + " ORDER BY o.user.id ASC")
    List<UUID> findSaleNotificationRecipientIds(
            @Param("listingId") UUID listingId,
            @Param("statuses") List<OfferStatus> statuses,
            @Param("excludedUserIds") List<UUID> excludedUserIds,
            Pageable pageable);
}
