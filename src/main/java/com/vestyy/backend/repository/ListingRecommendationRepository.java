package com.vestyy.backend.repository;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.dto.ListingSummaryDto;
import com.vestyy.backend.dto.ListingSummaryValueDto;
import com.vestyy.backend.entity.Listing;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Scalar JPQL projections; collection values are fetched only for the requested page. */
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
    @Query(value = """
            SELECT new com.vestyy.backend.dto.ListingSummaryDto(
                l.id, l.title, l.price, l.condition, l.status,
                seller.id, seller.firstName, seller.lastName, seller.profileImageKey,
                cover, l.createdAt, category.name, substring(l.description, 1, 160))
            FROM (
                SELECT scored.listingId AS listingId, scored.createdAt AS createdAt,
                    scored.tier AS tier, scored.titleScore AS titleScore,
                    row_number() OVER (
                        PARTITION BY scored.publisherId
                        ORDER BY scored.tier, scored.titleScore DESC, scored.createdAt DESC, scored.listingId DESC
                    ) AS publisherRank
                FROM (
                    SELECT l.id AS listingId, l.user.id AS publisherId, l.createdAt AS createdAt,
                        CASE
                            WHEN l.category.id = source.category.id
                                AND cast(function('listing_title_similarity', l.title, source.title) as double) >= :similarityThreshold
                                AND l.id IN (
                                    SELECT localListing.id FROM Listing localListing JOIN localListing.cities localCity
                                    WHERE localCity.id IN (
                                        SELECT sourceCity.id FROM Listing sourceListing JOIN sourceListing.cities sourceCity
                                        WHERE sourceListing.id = :id
                                    )
                                ) THEN 0
                            WHEN l.category.id = source.category.id
                                AND cast(function('listing_title_similarity', l.title, source.title) as double) >= :similarityThreshold THEN 1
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
                        cast(function('listing_title_similarity', l.title, source.title) as double) AS titleScore
            """ + SUGGESTION_CANDIDATES + """
                ) scored
            ) ranked
            JOIN Listing l ON l.id = ranked.listingId
            JOIN l.user seller JOIN l.category category
            LEFT JOIN l.assetKeys cover ON index(cover) = 0
            WHERE ranked.publisherRank <= 2
            ORDER BY ranked.tier, ranked.titleScore DESC, ranked.createdAt DESC, ranked.listingId DESC
            """, countQuery = """
            SELECT coalesce(sum(CASE WHEN publishers.matchCount > 2 THEN 2 ELSE publishers.matchCount END), 0)
            FROM (
                SELECT count(l.id) AS matchCount
            """ + SUGGESTION_CANDIDATES + """
                GROUP BY l.user.id
            ) publishers
            """)
    Page<ListingSummaryDto> suggestions(@Param("id") UUID id, @Param("status") ListingStatus status,
            @Param("similarityThreshold") double similarityThreshold, Pageable pageable);

    @Query(value = """
            SELECT new com.vestyy.backend.dto.ListingSummaryDto(
                l.id, l.title, l.price, l.condition, l.status,
                seller.id, seller.firstName, seller.lastName, seller.profileImageKey,
                cover, l.createdAt, category.name, substring(l.description, 1, 160))
            FROM Listing l
            JOIN l.user seller JOIN l.category category
            LEFT JOIN l.assetKeys cover ON index(cover) = 0
            WHERE l.status = :status AND l.id <> :id
                AND l.user.id = (
                    SELECT source.user.id FROM Listing source WHERE source.id = :id AND source.status = :status
                )
            ORDER BY l.createdAt DESC, l.id DESC
            """, countQuery = """
            SELECT count(l.id) FROM Listing l
            WHERE l.status = :status AND l.id <> :id
                AND l.user.id = (
                    SELECT source.user.id FROM Listing source WHERE source.id = :id AND source.status = :status
                )
            """)
    Page<ListingSummaryDto> publisherListings(@Param("id") UUID id, @Param("status") ListingStatus status, Pageable pageable);

    @Query("""
            SELECT new com.vestyy.backend.dto.ListingSummaryValueDto(l.id, color)
            FROM Listing l JOIN l.colors color WHERE l.id IN :ids ORDER BY l.id, color
            """)
    List<ListingSummaryValueDto> colors(@Param("ids") List<UUID> ids);

    @Query("""
            SELECT new com.vestyy.backend.dto.ListingSummaryValueDto(l.id, city.name)
            FROM Listing l JOIN l.cities city WHERE l.id IN :ids ORDER BY l.id, city.name, city.id
            """)
    List<ListingSummaryValueDto> cities(@Param("ids") List<UUID> ids);

    @Query("""
            SELECT new com.vestyy.backend.dto.ListingSummaryValueDto(l.id, size.name)
            FROM Listing l JOIN l.sizes size WHERE l.id IN :ids ORDER BY l.id, size.name, size.id
            """)
    List<ListingSummaryValueDto> sizes(@Param("ids") List<UUID> ids);
}
