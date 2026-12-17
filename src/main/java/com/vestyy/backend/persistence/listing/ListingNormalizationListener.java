package com.vestyy.backend.persistence.listing;

import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.service.listing.ListingNormalizationService;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Synchronizes derived listing search fields immediately before JPA inserts and updates.
 *
 * <p>Spring supplies the shared normalization service through Hibernate's managed entity listener
 * support. Original display fields are preserved. Bulk JPQL updates and native SQL writes bypass
 * these callbacks and must maintain normalized fields separately.
 */
@Component
@RequiredArgsConstructor
public class ListingNormalizationListener {
    private final ListingNormalizationService normalization;

    /**
     * Recomputes both internal search fields from the current original text.
     *
     * @param listing entity about to be inserted or updated; normalized input values are
     *     overwritten
     */
    @PrePersist
    @PreUpdate
    public void normalize(Listing listing) {
        listing.setNormalizedTitle(normalization.normalize(listing.getTitle()));
        listing.setNormalizedDescription(normalization.normalize(listing.getDescription()));
    }
}
