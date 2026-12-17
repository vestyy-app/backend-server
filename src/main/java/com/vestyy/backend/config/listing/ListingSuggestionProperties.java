package com.vestyy.backend.config.listing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "app.listing-suggestions")
public record ListingSuggestionProperties(
        @DefaultValue("0.30") double titleSimilarityThreshold) {

    public ListingSuggestionProperties {
        if (!Double.isFinite(titleSimilarityThreshold)
                || titleSimilarityThreshold < 0
                || titleSimilarityThreshold > 1) {
            throw new IllegalArgumentException("Listing suggestion similarity threshold must be between 0 and 1");
        }
    }
}
