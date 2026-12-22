package com.vestyy.backend.repository.listing;

import com.vestyy.backend.entity.listing.Favorite;
import com.vestyy.backend.entity.listing.Listing;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Instant;
import java.util.UUID;

/** Scalar favorite existence checks include session revocation without a separate account lookup. */
final class FavoriteStatus {
    static final String HQL = """
            CASE WHEN :viewerId IS NOT NULL AND EXISTS (
                SELECT likedFavorite.id FROM Favorite likedFavorite
                WHERE likedFavorite.listing.id = l.id AND likedFavorite.user.id = :viewerId
                  AND (likedFavorite.user.passwordChangedAt IS NULL OR :authenticatedAt > likedFavorite.user.passwordChangedAt)
            ) THEN TRUE ELSE FALSE END
            """;

    private FavoriteStatus() {}

    static Expression<Boolean> selection(
            CriteriaQuery<?> query,
            Root<Listing> listing,
            CriteriaBuilder builder,
            UUID viewerId,
            Instant authenticatedAt) {
        if (viewerId == null) return builder.literal(false);
        Subquery<Integer> liked = query.subquery(Integer.class);
        Root<Favorite> favorite = liked.from(Favorite.class);
        Predicate currentSession = builder.isNull(favorite.get("user").get("passwordChangedAt"));
        if (authenticatedAt != null) {
            currentSession = builder.or(
                    currentSession, builder.lessThan(favorite.get("user").get("passwordChangedAt"), authenticatedAt));
        }
        liked.select(builder.literal(1))
                .where(
                        builder.equal(favorite.get("listing").get("id"), listing.get("id")),
                        builder.equal(favorite.get("user").get("id"), viewerId),
                        currentSession);
        return builder.exists(liked);
    }
}
