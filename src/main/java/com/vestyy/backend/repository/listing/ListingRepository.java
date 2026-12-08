package com.vestyy.backend.repository.listing;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.entity.listing.Listing;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ListingRepository extends JpaRepository<Listing, UUID>, JpaSpecificationExecutor<Listing> {

    @Query("select l.id from Listing l where l.user.id = :userId")
    List<UUID> findIdsByUserId(@Param("userId") UUID userId);

    /** Database cascades remove listing collections, favorites, offers, chats and messages. */
    @Modifying
    @Query(value = "delete from listings where user_id = :userId", nativeQuery = true)
    void deleteAllByUserId(@Param("userId") UUID userId);

    boolean existsByIdAndStatus(UUID id, ListingStatus status);

    @EntityGraph(type = EntityGraph.EntityGraphType.LOAD, attributePaths = {"user", "category"})
    Optional<Listing> findByIdAndStatus(UUID id, ListingStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Listing> findForUpdateById(UUID id);

    /**
     * Locks the listing for the duration of a favorite mutation.
     *
     * @param id The UUID of the listing.
     * @return The locked listing, if it exists.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Listing> findForFavoriteMutationById(UUID id);

}
