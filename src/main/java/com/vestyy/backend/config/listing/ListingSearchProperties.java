package com.vestyy.backend.config.listing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Binds and validates the {@code app.listing-search} ranking configuration.
 *
 * <p>Defaults allocate 41.18% to exact matching, 29.41% to fuzzy matching, 17.65% to phonetic
 * matching and 11.76% to recency. Custom weights are relative and divided by their sum when
 * scoring; a zero weight disables that signal for eligibility. Text thresholds apply after the
 * title/description preference has been calculated.
 *
 * @param exactWeight relative contribution of exact keyword matching, in [0, 1]
 * @param fuzzyWeight relative contribution of trigram similarity, in [0, 1]
 * @param phoneticWeight relative contribution of Double Metaphone coverage, in [0, 1]
 * @param recencyWeight relative contribution of listing freshness, in [0, 1]
 * @param fuzzyThreshold minimum fuzzy score for candidate admission, greater than zero and at most
 *     one
 * @param phoneticThreshold minimum phonetic score for candidate admission, greater than zero and at
 *     most one
 * @param recencyHalfLifeDays positive age in days at which the recency signal equals one half
 */
@ConfigurationProperties(prefix = "app.listing-search")
public record ListingSearchProperties(
        @DefaultValue("0.4118") double exactWeight,
        @DefaultValue("0.2941") double fuzzyWeight,
        @DefaultValue("0.1765") double phoneticWeight,
        @DefaultValue("0.1176") double recencyWeight,
        @DefaultValue("0.45") double fuzzyThreshold,
        @DefaultValue("1.0") double phoneticThreshold,
        @DefaultValue("30") double recencyHalfLifeDays) {

    /**
     * Rejects non-finite settings, out-of-range weights or thresholds, and a non-positive
     * half-life.
     *
     * @throws IllegalArgumentException if any setting is invalid or every text weight is zero
     */
    public ListingSearchProperties {
        for (double weight : new double[] {exactWeight, fuzzyWeight, phoneticWeight, recencyWeight}) {
            if (!Double.isFinite(weight) || weight < 0 || weight > 1) {
                throw new IllegalArgumentException("Search weights must be finite and between 0 and 1");
            }
        }
        if (exactWeight + fuzzyWeight + phoneticWeight <= 0) {
            throw new IllegalArgumentException("At least one text search weight must be positive");
        }
        for (double threshold : new double[] {fuzzyThreshold, phoneticThreshold}) {
            if (!Double.isFinite(threshold) || threshold <= 0 || threshold > 1) {
                throw new IllegalArgumentException("Search thresholds must be finite and greater than 0, up to 1");
            }
        }
        if (!Double.isFinite(recencyHalfLifeDays) || recencyHalfLifeDays <= 0) {
            throw new IllegalArgumentException("Search recency half-life must be finite and positive");
        }
    }
}
