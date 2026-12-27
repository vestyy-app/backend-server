package com.vestyy.backend.repository.listing;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.entity.listing.Listing;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ListingRepository extends JpaRepository<Listing, UUID>, JpaSpecificationExecutor<Listing> {

    @Query("SELECT l.id FROM Listing l WHERE l.user.id = :userId AND l.store IS NULL")
    List<UUID> findIdsByUserId(@Param("userId") UUID userId);

    @Query("SELECT l.id FROM Listing l WHERE l.store.id = :storeId")
    List<UUID> findIdsByStoreId(@Param("storeId") UUID storeId);

    boolean existsByIdAndStatus(UUID id, ListingStatus status);

    @EntityGraph(
            type = EntityGraph.EntityGraphType.LOAD,
            attributePaths = {"user", "category", "store", "store.owner"})
    Optional<Listing> findByIdAndStatus(UUID id, ListingStatus status);

    interface Detail {
        Listing getListing();

        boolean getLiked();
    }

    @EntityGraph(
            type = EntityGraph.EntityGraphType.LOAD,
            attributePaths = {"user", "category", "store", "store.owner"})
    @Query("SELECT l AS listing, " + FavoriteStatus.HQL
            + " AS liked FROM Listing l WHERE l.id = :id AND l.status IN :statuses")
    Optional<Detail> findDetail(
            @Param("id") UUID id,
            @Param("statuses") List<ListingStatus> statuses,
            @Param("viewerId") UUID viewerId,
            @Param("authenticatedAt") Instant authenticatedAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Listing> findForUpdateById(UUID id);

    /**
     * Locks the listing while creating a favorite; removal uses an ordinary lookup.
     *
     * @param id The UUID of the listing.
     * @return The locked listing, if it exists.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Listing> findForFavoriteMutationById(UUID id);
}
