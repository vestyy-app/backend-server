package com.vestyy.backend.entity.listing;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ListingJsonTest {
    @Test
    void serializesDisplayTextWithoutExposingInternalSearchText() {
        Listing listing = Listing.builder()
                .title("Écharpe bleue")
                .description("Original display text")
                .normalizedTitle("internal normalized title")
                .normalizedDescription("internal normalized description")
                .build();
        JsonNode json = JsonMapper.builder().build().valueToTree(listing);
        assertEquals("Écharpe bleue", json.get("title").asString());
        assertEquals("Original display text", json.get("description").asString());
        assertFalse(json.has("normalizedTitle"));
        assertFalse(json.has("normalizedDescription"));
    }
}
