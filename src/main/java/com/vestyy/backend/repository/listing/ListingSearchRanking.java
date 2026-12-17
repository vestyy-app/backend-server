package com.vestyy.backend.repository.listing;

import com.vestyy.backend.config.listing.ListingSearchProperties;
import com.vestyy.backend.entity.listing.Listing;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;

/**
 * Builds PostgreSQL criteria expressions for text eligibility and weighted relevance.
 *
 * <p>Exact matching reads the stored {@code search_vector}; fuzzy and phonetic matching read
 * persisted ICU-normalized fields through PostgreSQL functions. All text signals are bounded to [0,
 * 1], with title matches preferred over combined title/description matches. Recency influences rank
 * only after a text signal admits the listing.
 *
 * <p>This class constructs SQL expressions without executing queries or normalizing text. The
 * specification adds stable tie-breakers and the repository applies pagination in SQL.
 */
final class ListingSearchRanking {
    private final HibernateCriteriaBuilder builder;
    private final Root<Listing> listing;
    private final ListingSearchProperties properties;

    /** All query lexemes match the stored title/description vector, regardless of field weight. */
    private final Expression<Boolean> exactMatch;

    /** One for a title-only match, 0.65 for a combined-text match, otherwise zero. */
    private final Expression<Double> exact;

    /** Minimum query-word trigram similarity, with combined-text matches discounted to 0.65. */
    private final Expression<Double> fuzzy;

    /** Phonetic query-word coverage, with combined-text matches discounted to 0.65. */
    private final Expression<Double> phonetic;

    /**
     * Creates reusable text expressions for one listing root and normalized query.
     *
     * <p>Title-only exact matching selects weight A from the stored vector. For fuzzy and phonetic
     * signals, the larger of the title score and 0.65 times the combined text score wins. Phonetic
     * coverage uses distinct query words of at least three characters; unsupported scripts have no
     * phonetic codes.
     *
     * @param listing listing root in the result or count query
     * @param builder Hibernate criteria builder with PostgreSQL SQL-expression support
     * @param term non-blank query already normalized using the persisted fields' ICU rules
     * @param properties validated ranking configuration
     */
    ListingSearchRanking(
            Root<Listing> listing, HibernateCriteriaBuilder builder, String term, ListingSearchProperties properties) {
        this.builder = builder;
        this.listing = listing;
        this.properties = properties;
        Expression<String> title = listing.get("normalizedTitle");
        Expression<String> document =
                builder.concat(builder.concat(title, " "), builder.coalesce(listing.get("normalizedDescription"), ""));
        Expression<String> search = builder.value(term.strip());
        exactMatch = builder.sql("""
                        search_vector @@ plainto_tsquery('pg_catalog.simple', ?)
                        """, Boolean.class, search);
        Expression<Boolean> titleMatch = builder.sql("""
                        ts_filter(search_vector, '{A}') @@
                            plainto_tsquery('pg_catalog.simple', ?)
                        """, Boolean.class, search);
        exact = builder.<Double>selectCase()
                .when(titleMatch, 1.0)
                .when(exactMatch, 0.65)
                .otherwise(0.0);
        fuzzy = builder.function(
                "greatest",
                Double.class,
                builder.function("listing_normalized_fuzzy_score", Double.class, title, search),
                builder.prod(0.65, builder.function("listing_normalized_fuzzy_score", Double.class, document, search)));
        phonetic = builder.function(
                "greatest",
                Double.class,
                builder.function("listing_normalized_phonetic_score", Double.class, title, search),
                builder.prod(
                        0.65, builder.function("listing_normalized_phonetic_score", Double.class, document, search)));
    }

    /**
     * Builds candidate eligibility from enabled text signals using OR semantics.
     *
     * <p>A positive-weight exact match qualifies immediately. Otherwise, fuzzy or phonetic
     * similarity must meet its configured threshold. A zero-weight signal cannot admit a result;
     * recency never admits one. Availability and user filters are applied separately by {@link
     * ListingSearchSpecification}.
     *
     * @return predicate shared by the result query and its count query
     */
    Predicate matches() {
        return builder.or(
                properties.exactWeight() > 0 ? builder.isTrue(exactMatch) : builder.disjunction(),
                properties.fuzzyWeight() > 0 ? builder.ge(fuzzy, properties.fuzzyThreshold()) : builder.disjunction(),
                properties.phoneticWeight() > 0
                        ? builder.ge(phonetic, properties.phoneticThreshold())
                        : builder.disjunction());
    }

    /**
     * Combines the text signals and recency into a normalized relevance score.
     *
     * <p>Recency is {@code 1 / (1 + ageDays / recencyHalfLifeDays)}. It is one for a newly created
     * listing, one half after the configured half-life, and capped at one for future timestamps.
     * Database transaction time supplies the clock. The weighted signal sum is divided by the total
     * configured weight, so custom relative weights remain comparable. The defaults total one.
     *
     * @return score expression in [0, 1] for result ordering; does not filter or execute a query
     */
    Expression<Double> score() {
        Expression<Double> recency = builder.sql(
                """
                        (1.0 / (1.0 + GREATEST(extract(epoch FROM (current_timestamp - ?)), 0.0) / (? * 86400.0)))
                        """, Double.class, listing.get("createdAt"), builder.value(properties.recencyHalfLifeDays()));
        Expression<Double> textScore = builder.sum(
                builder.prod(properties.exactWeight(), exact),
                builder.sum(
                        builder.prod(properties.fuzzyWeight(), fuzzy),
                        builder.prod(properties.phoneticWeight(), phonetic)));
        double total = properties.exactWeight()
                + properties.fuzzyWeight()
                + properties.phoneticWeight()
                + properties.recencyWeight();
        return builder.toDouble(
                builder.quot(builder.sum(textScore, builder.prod(properties.recencyWeight(), recency)), total));
    }
}
