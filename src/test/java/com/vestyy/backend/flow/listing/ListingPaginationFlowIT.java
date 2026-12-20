package com.vestyy.backend.flow.listing;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.support.PostgresTestInitializer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ContextConfiguration(initializers = PostgresTestInitializer.class)
class ListingPaginationFlowIT extends AbstractControllerTest {
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void listingTotalsRespectSearchOwnerAndStatusFilters() throws Exception {
        for (int index = 0; index < 5; index++) {
            createTestListing("Paged coat " + index, testUser, testCity, testCategory);
        }
        Listing pending = createTestListing("Paged coat pending", testUser, testCity, testCategory);
        pending.setStatus(ListingStatus.PENDING);
        listingRepository.saveAndFlush(pending);
        User other = otherUser();
        createTestListing("Paged coat other owner", other, testCity, testCategory);
        mockMvc.perform(get("/api/listings/search")
                        .param("query", "Paged coat")
                        .param("size", "2")
                        .param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(6))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.content").doesNotExist())
                .andExpect(jsonPath("$.pageable").doesNotExist())
                .andExpect(jsonPath("$.sort").doesNotExist());
        mockMvc.perform(get("/api/listings/mine")
                        .with(authenticatedUser(testUser))
                        .param("status", "AVAILABLE")
                        .param("size", "2")
                        .param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.content").doesNotExist())
                .andExpect(jsonPath("$.pageable").doesNotExist())
                .andExpect(jsonPath("$.sort").doesNotExist());
        mockMvc.perform(get("/api/listings/pending")
                        .with(authenticatedUser(testUser))
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void latestListingsArePublicAvailableAndNewestFirstAcrossCategories() throws Exception {
        Listing older = createTestListing("Older", testUser, testCity, testCategory);
        Category otherCategory = categoryRepository.saveAndFlush(Category.builder()
                .id(UUID.randomUUID())
                .code("other_category")
                .slug("other-category")
                .build());
        Listing newer = createTestListing("Newer", testUser, testCity, otherCategory);
        Listing pending = createTestListing("Hidden", testUser, testCity, testCategory);
        pending.setStatus(ListingStatus.PENDING);
        listingRepository.saveAndFlush(pending);
        // Set explicit timestamps so ordering never depends on test execution speed.
        jdbcTemplate.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")),
                older.getId());
        jdbcTemplate.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-02T00:00:00Z")),
                newer.getId());
        mockMvc.perform(get("/api/listings/latest").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(newer.getId().toString()))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get("/api/listings/latest").param("size", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(older.getId().toString()));
    }

    @Test
    void favoritesRemainScopedAndCountedAfterRemovingTheLastItemOnAPage() throws Exception {
        User owner = otherUser();
        Listing last = null;
        for (int index = 0; index < 5; index++) {
            last = createTestListing("Saved " + index, owner, testCity, testCategory);
            mockMvc.perform(post("/api/listings/{id}/favorite", last.getId()).with(authenticatedUser(testUser)))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/listings/favorites")
                        .with(authenticatedUser(testUser))
                        .param("size", "2")
                        .param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.content").doesNotExist())
                .andExpect(jsonPath("$.pageable").doesNotExist())
                .andExpect(jsonPath("$.sort").doesNotExist());
        mockMvc.perform(get("/api/listings/favorites")
                        .with(authenticatedUser(testUser))
                        .param("listingIds", last.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(last.getId().toString()))
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(delete("/api/listings/{id}/favorite", last.getId()).with(authenticatedUser(testUser)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/listings/favorites")
                        .with(authenticatedUser(testUser))
                        .param("size", "2")
                        .param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get("/api/listings/favorites").with(authenticatedUser(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void listingCollectionsDefaultToTwentyItemsPerPage() throws Exception {
        for (String path : List.of(
                "/api/listings",
                "/api/listings/latest",
                "/api/listings/search",
                "/api/listings/mine",
                "/api/listings/pending",
                "/api/listings/favorites")) {
            mockMvc.perform(get(path).with(authenticatedUser(testUser)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.size").value(20));
        }
    }

    @Test
    void rejectsInvalidPaginationOnEveryListingCollection() throws Exception {
        for (String path : List.of(
                "/api/listings/latest",
                "/api/listings",
                "/api/listings/search",
                "/api/listings/mine",
                "/api/listings/pending",
                "/api/listings/favorites")) {
            mockMvc.perform(get(path).with(authenticatedUser(testUser)).param("size", "0"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get(path).with(authenticatedUser(testUser)).param("size", "101"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get(path).with(authenticatedUser(testUser)).param("page", "-1"))
                    .andExpect(status().isBadRequest());
        }
    }

    private User otherUser() {
        return userRepository.saveAndFlush(User.builder()
                .slug("fixture-" + UUID.randomUUID())
                .id(UUID.randomUUID())
                .email("pagination-owner@example.com")
                .firstName("Other")
                .lastName("Owner")
                .emailVerified(true)
                .build());
    }
}
