package com.vestyy.backend.repository.listing;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.dto.listing.ListingSummaryValueDto;
import com.vestyy.backend.entity.listing.Listing;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * PostgreSQL-backed listing recommendation projections without eager entity hydration.
 *
 * <p>Recommendation ranking compares persisted ICU-normalized titles. Candidate selection,
 * publisher limits, totals and pagination run in the database. Collection values are loaded
 * separately for the selected page so joins cannot duplicate listings or inflate totals.
 */
public interface ListingRecommendationRepository extends Repository<Listing, UUID> {

    // Only eligibility is shared; the count does not need title scores or window ranking.
    String SUGGESTION_CANDIDATES = """
            FROM Listing source, Listing l
            WHERE source.id = :id AND source.status = :status
                AND l.status = :status AND l.id <> source.id
                AND (l.category.id = source.category.id OR l.id IN (
                    SELECT localListing.id FROM Listing localListing JOIN localListing.cities localCity
                    WHERE localCity.id IN (
                        SELECT sourceCity.id FROM Listing sourceListing JOIN sourceListing.cities sourceCity
                        WHERE sourceListing.id = :id
                    )
                ))
            """;

    // Choose each publisher's best two before pagination; the count applies the same cap.
    /**
     * Ranks alternatives by category, title similarity and shared city, excluding the source.
     * Similar category titles with a shared city rank first, followed by similar category titles,
     * category plus city, category alone and city alone. Similarity, creation time and ID break
     * ties. Each publisher contributes at most two candidates before pagination; the total applies
     * the same cap.
     *
     * @param id source listing ID
     * @param status required visibility status for both source and candidate listings
     * @param similarityThreshold minimum normalized-title similarity for the two strongest tiers
     * @param pageable database page bounds; relevance ordering is defined by the query
     * @return ranked scalar summaries and the publisher-capped total
     */
    @Query(
            value = """
                    SELECT NEW com.vestyy.backend.dto.listing.ListingSummaryDto(
                        l.id, l.title, l.price, l.condition, l.status,
                        seller.id, CASE WHEN shop.id IS NOT NULL THEN shop.slug ELSE seller.slug END,
                        CASE WHEN shop.id IS NOT NULL THEN shop.shopName ELSE seller.firstName END, CASE WHEN shop.id IS NOT NULL THEN NULL ELSE seller.lastName END, CASE WHEN shop.id IS NOT NULL THEN shop.profileImageKey ELSE seller.profileImageKey END,
                        cover, l.createdAt, category.code,
                        shop.id, CASE WHEN shop.id IS NOT NULL THEN shop.shopName ELSE TRIM(CONCAT(seller.firstName, ' ', seller.lastName)) END,
                        CASE WHEN shop.id IS NOT NULL THEN shop.createdAt ELSE seller.createdAt END,
                        CASE WHEN shop.includeLocation = TRUE THEN shop.address ELSE NULL END,
                    """ + FavoriteStatus.HQL + """
                        )
                    FROM (
                        SELECT scored.listingId AS listingId, scored.createdAt AS createdAt,
                            scored.tier AS tier, scored.titleScore AS titleScore,
                            ROW_NUMBER() OVER (
                                PARTITION BY scored.publisherId
                                ORDER BY scored.tier, scored.titleScore DESC, scored.createdAt DESC, scored.listingId DESC
                            ) AS publisherRank
                        FROM (
                            SELECT l.id AS listingId, CONCAT(CASE WHEN l.store.id IS NULL THEN 'user:' ELSE 'store:' END, CAST(COALESCE(l.store.id, l.user.id) AS string)) AS publisherId, l.createdAt AS createdAt,
                                CASE
                                    WHEN l.category.id = source.category.id
                                        AND CAST(FUNCTION('similarity', l.normalizedTitle, source.normalizedTitle) AS double) >= :similarityThreshold
                                        AND l.id IN (
                                            SELECT localListing.id FROM Listing localListing JOIN localListing.cities localCity
                                            WHERE localCity.id IN (
                                                SELECT sourceCity.id FROM Listing sourceListing JOIN sourceListing.cities sourceCity
                                                WHERE sourceListing.id = :id
                                            )
                                        ) THEN 0
                                    WHEN l.category.id = source.category.id
                                        AND CAST(FUNCTION('similarity', l.normalizedTitle, source.normalizedTitle) AS double) >= :similarityThreshold THEN 1
                                    WHEN l.category.id = source.category.id
                                        AND l.id IN (
                                            SELECT localListing.id FROM Listing localListing JOIN localListing.cities localCity
                                            WHERE localCity.id IN (
                                                SELECT sourceCity.id FROM Listing sourceListing JOIN sourceListing.cities sourceCity
                                                WHERE sourceListing.id = :id
                                            )
                                        ) THEN 2
                                    WHEN l.category.id = source.category.id THEN 3
                                    ELSE 4
                                END AS tier,
                                CAST(FUNCTION('similarity', l.normalizedTitle, source.normalizedTitle) AS double) AS titleScore
                    """ + SUGGESTION_CANDIDATES + """
                                ) scored
                            ) ranked
                            JOIN Listing l ON l.id = ranked.listingId
                            LEFT JOIN l.user seller LEFT JOIN l.store shop JOIN l.category category
                            LEFT JOIN l.assetKeys cover ON INDEX(cover) = 0
                            WHERE ranked.publisherRank <= 2
                            ORDER BY ranked.tier, ranked.titleScore DESC, ranked.createdAt DESC, ranked.listingId DESC
                            """,
            countQuery = """
                    SELECT COALESCE(SUM(CASE WHEN publishers.matchCount > 2 THEN 2 ELSE publishers.matchCount END), 0)
                    FROM (
                        SELECT COUNT(l.id) AS matchCount
                    """ + SUGGESTION_CANDIDATES + """
                                GROUP BY l.store.id, CASE WHEN l.store.id IS NULL THEN l.user.id ELSE NULL END
                            ) publishers
                            """)
    Page<ListingSummaryDto> suggestions(
            @Param("id") UUID id,
            @Param("status") ListingStatus status,
            @Param("similarityThreshold") double similarityThreshold,
            @Param("viewerId") UUID viewerId,
            @Param("authenticatedAt") Instant authenticatedAt,
            Pageable pageable);

    /**
     * Lists the source publisher's other listings with the requested status, newest first. Unlike
     * recommendations, these results have no two-listing limit per publisher.
     *
     * @param id source listing ID to exclude from results
     * @param status required status for the source and its publisher's other listings
     * @param pageable database page bounds
     * @return scalar publisher listing summaries and the complete matching total
     */
    @Query(value = """
                    SELECT NEW com.vestyy.backend.dto.listing.ListingSummaryDto(
                        l.id, l.title, l.price, l.condition, l.status,
                        seller.id, CASE WHEN shop.id IS NOT NULL THEN shop.slug ELSE seller.slug END,
                        CASE WHEN shop.id IS NOT NULL THEN shop.shopName ELSE seller.firstName END, CASE WHEN shop.id IS NOT NULL THEN NULL ELSE seller.lastName END, CASE WHEN shop.id IS NOT NULL THEN shop.profileImageKey ELSE seller.profileImageKey END,
                        cover, l.createdAt, category.code,
                        shop.id, CASE WHEN shop.id IS NOT NULL THEN shop.shopName ELSE TRIM(CONCAT(seller.firstName, ' ', seller.lastName)) END,
                        CASE WHEN shop.id IS NOT NULL THEN shop.createdAt ELSE seller.createdAt END,
                        CASE WHEN shop.includeLocation = TRUE THEN shop.address ELSE NULL END,
                    """ + FavoriteStatus.HQL + """
                        )
                    FROM Listing l
                    LEFT JOIN l.user seller LEFT JOIN l.store shop JOIN l.category category
                    LEFT JOIN l.assetKeys cover ON INDEX(cover) = 0
                    WHERE l.status = :status AND l.id <> :id
                        AND ((l.store IS NULL AND l.user.id = (
                            SELECT source.user.id FROM Listing source WHERE source.id = :id AND source.status = :status AND source.store IS NULL
                        )) OR l.store.id = (
                            SELECT source.store.id FROM Listing source WHERE source.id = :id AND source.status = :status
                        ))
                    ORDER BY l.createdAt DESC, l.id DESC
                    """, countQuery = """
                    SELECT COUNT(l.id) FROM Listing l
                    WHERE l.status = :status AND l.id <> :id
                        AND ((l.store IS NULL AND l.user.id = (
                            SELECT source.user.id FROM Listing source WHERE source.id = :id AND source.status = :status AND source.store IS NULL
                        )) OR l.store.id = (
                            SELECT source.store.id FROM Listing source WHERE source.id = :id AND source.status = :status
                        ))
                    """)
    Page<ListingSummaryDto> publisherListings(
            @Param("id") UUID id,
            @Param("status") ListingStatus status,
            @Param("viewerId") UUID viewerId,
            @Param("authenticatedAt") Instant authenticatedAt,
            Pageable pageable);

    /**
     * Loads color values only for the selected listing IDs, in deterministic listing/value order.
     *
     * @param ids non-empty IDs from the current result page
     * @return scalar listing/value pairs for summary enrichment
     */
    @Query("""
            SELECT NEW com.vestyy.backend.dto.listing.ListingSummaryValueDto(l.id, color)
            FROM Listing l JOIN l.colors color WHERE l.id IN :ids ORDER BY l.id, color
            """)
    List<ListingSummaryValueDto> colors(@Param("ids") List<UUID> ids);

    /**
     * Loads city names only for the selected listing IDs, in deterministic listing/value order.
     *
     * @param ids non-empty IDs from the current result page
     * @return scalar listing/value pairs for summary enrichment
     */
    @Query("""
            SELECT NEW com.vestyy.backend.dto.listing.ListingSummaryValueDto(l.id, city.name)
            FROM Listing l JOIN l.cities city WHERE l.id IN :ids ORDER BY l.id, city.name, city.id
            """)
    List<ListingSummaryValueDto> cities(@Param("ids") List<UUID> ids);

    /**
     * Loads size names only for the selected listing IDs, in deterministic listing/value order.
     *
     * @param ids non-empty IDs from the current result page
     * @return scalar listing/value pairs for summary enrichment
     */
    @Query("""
            SELECT NEW com.vestyy.backend.dto.listing.ListingSummaryValueDto(l.id, size.name)
            FROM Listing l JOIN l.sizes size WHERE l.id IN :ids ORDER BY l.id, size.name, size.id
            """)
    List<ListingSummaryValueDto> sizes(@Param("ids") List<UUID> ids);
}
