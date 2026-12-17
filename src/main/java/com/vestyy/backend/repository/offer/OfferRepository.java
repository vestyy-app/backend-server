package com.vestyy.backend.repository.offer;

import com.vestyy.backend.entity.offer.Offer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OfferRepository extends JpaRepository<Offer, UUID> {
    boolean existsByUserIdAndListingId(UUID userId, UUID listingId);

    List<Offer> findByListingId(UUID listingId);

    Optional<Offer> findByIdAndListingId(UUID id, UUID listingId);

    @EntityGraph(attributePaths = {"listing", "user"})
    Page<Offer> findByUser_IdOrderByCreatedAtDescIdDesc(UUID userId, Pageable pageable);

    @EntityGraph(attributePaths = {"listing", "user"})
    Page<Offer> findByListing_Store_IdOrderByCreatedAtDescIdDesc(UUID storeId, Pageable pageable);

    @EntityGraph(attributePaths = {"listing", "user"})
    Page<Offer> findByListing_User_IdAndListing_StoreIsNullOrderByCreatedAtDescIdDesc(UUID userId, Pageable pageable);
}
