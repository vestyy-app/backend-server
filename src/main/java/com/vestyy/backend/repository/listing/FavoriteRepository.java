package com.vestyy.backend.repository.listing;

import com.vestyy.backend.entity.listing.Favorite;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

/**
 * Persists user-to-listing favorites.
 */
@Repository
public interface FavoriteRepository extends JpaRepository<Favorite, UUID> {

    /**
     * @param user The user who may have saved the listing.
     * @param listing The listing to check.
     * @return Whether the user has favorited the listing.
     */
    boolean existsByUserAndListing(User user, Listing listing);

    /**
     * Deletes the user's favorite for the listing, if present.
     *
     * @param user The user whose favorite should be deleted.
     * @param listing The listing to remove from favorites.
     */
    @Modifying
    @Query("delete from Favorite favorite where favorite.user = :user and favorite.listing = :listing")
    void deleteByUserAndListing(User user, Listing listing);

}
