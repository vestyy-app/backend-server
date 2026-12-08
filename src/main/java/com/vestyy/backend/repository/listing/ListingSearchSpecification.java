package com.vestyy.backend.repository.listing;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.config.listing.ListingSearchProperties;
import com.vestyy.backend.dto.listing.ListingSearchFilters;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.entity.listing.Listing;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

/**
 * Builds public listing eligibility and ordering for both result and count queries.
 *
 * <p>Only available listings qualify. Different filter groups are combined with AND,
 * while values within a collection filter use OR semantics. Correlated EXISTS queries
 * avoid multiplying result rows when several cities, sizes, colors or contact types match.
 *
 * <p>PostgreSQL uses {@link ListingSearchRanking}; other databases use substring matching
 * against the same persisted ICU-normalized fields. Ordering is applied only to listing
 * entity or summary queries, keeping counts free of ordering and recency calculations.
 */
public final class ListingSearchSpecification {

    private ListingSearchSpecification() {
    }

    /**
     * Creates a specification that applies search eligibility before database pagination.
     *
     * <p>A blank original query means browse newest first. A non-blank original query
     * that normalizes to nothing, such as punctuation alone, matches no listings.
     * Ranked results sort by score, creation timestamp and ID descending; browse and
     * substring results sort by creation timestamp and ID descending.
     *
     * @param filters original query and explicit filters; null lists are normalized by the DTO
     * @param postgres whether the active database supports the PostgreSQL search schema and functions
     * @param categoryIds resolved category IDs, including descendants when requested; empty means unrestricted
     * @param searchProperties validated ranking weights, candidate thresholds and recency settings
     * @param normalizedQuery query processed by the same ICU rules as persisted listing text
     * @return reusable eligibility specification with result-only ordering and identical count predicates
     */
    public static Specification<Listing> matching(ListingSearchFilters filters, boolean postgres, Set<UUID> categoryIds, ListingSearchProperties searchProperties, String normalizedQuery) {
        return (listing, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(builder.equal(listing.get("status"), ListingStatus.AVAILABLE));

            List<Order> ordering = new ArrayList<>();
            if (StringUtils.hasText(filters.query())) {
                if (!StringUtils.hasText(normalizedQuery)) {
                    predicates.add(builder.disjunction());
                } else if (postgres) {
                    ListingSearchRanking ranking = new ListingSearchRanking(listing, (HibernateCriteriaBuilder) builder, normalizedQuery, searchProperties);
                    predicates.add(ranking.matches());
                    if (Listing.class.equals(query.getResultType()) || ListingSummaryDto.class.equals(query.getResultType())) {
                        ordering.add(builder.desc(ranking.score()));
                    }
                } else {
                    String pattern = "%" + normalizedQuery.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                    predicates.add(builder.or(builder.like(listing.get("normalizedTitle"), pattern, '!'), builder.like(listing.get("normalizedDescription"), pattern, '!')));
                }
            }
            if (!categoryIds.isEmpty()) {
                predicates.add(listing.get("category").get("id").in(categoryIds));
            }
            if (filters.brandId() != null) {
                predicates.add(builder.equal(listing.get("brandId"), filters.brandId()));
            }
            if (!filters.cityIds().isEmpty()) {
                Subquery<Integer> city = query.subquery(Integer.class);
                city.select(builder.literal(1)).where(
                        city.correlate(listing).join("cities").get("id").in(filters.cityIds()));
                predicates.add(builder.exists(city));
            }
            if (!filters.sizeIds().isEmpty()) {
                Subquery<Integer> size = query.subquery(Integer.class);
                size.select(builder.literal(1)).where(
                        size.correlate(listing).join("sizes").get("id").in(filters.sizeIds()));
                predicates.add(builder.exists(size));
            }
            if (StringUtils.hasText(filters.gender())) {
                predicates.add(builder.equal(builder.lower(listing.get("gender")), normalize(filters.gender())));
            }
            if (!filters.colors().isEmpty()) {
                predicates.add(colorMatches(query, listing, builder, filters.colors()));
            }
            if (!filters.conditions().isEmpty()) {
                predicates.add(listing.get("condition").in(filters.conditions()));
            }
            if (!filters.contactTypes().isEmpty()) {
                Subquery<Integer> contactType = query.subquery(Integer.class);
                contactType.select(builder.literal(1)).where(contactType.correlate(listing).join("contactTypes").in(filters.contactTypes()));
                predicates.add(builder.exists(contactType));
            }
            if (filters.minPrice() != null) {
                predicates.add(builder.ge(listing.get("price"), filters.minPrice()));
            }
            if (filters.maxPrice() != null) {
                predicates.add(builder.le(listing.get("price"), filters.maxPrice()));
            }

            if ((Listing.class.equals(query.getResultType()) || ListingSummaryDto.class.equals(query.getResultType()))) {
                ordering.add(builder.desc(listing.get("createdAt")));
                ordering.add(builder.desc(listing.get("id")));
                query.orderBy(ordering);
            }
            return builder.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Matches at least one selected color without joining the outer query to the color collection.
     *
     * @param query owning criteria query used to create the correlated subquery
     * @param listing outer listing root
     * @param builder criteria expression builder
     * @param selectedColors color values compared without case or surrounding whitespace
     * @return EXISTS predicate that preserves one outer row per listing
     */
    private static Predicate colorMatches(
            CriteriaQuery<?> query, Root<Listing> listing, CriteriaBuilder builder, List<String> selectedColors) {
        Subquery<Integer> colors = query.subquery(Integer.class);
        colors.select(builder.literal(1)).where(
                builder.lower(colors.correlate(listing).join("colors"))
                        .in(selectedColors.stream().map(ListingSearchSpecification::normalize).distinct().toList()));
        return builder.exists(colors);
    }

    /**
     * Canonicalizes catalog filter values; full-text queries use the ICU normalization service instead.
     *
     * @param value non-null color or gender value
     * @return stripped, locale-independent lowercase value
     */
    private static String normalize(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }
}
