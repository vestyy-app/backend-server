package com.vestyy.backend.flow.listing;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.service.listing.ListingService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Transactional
@Testcontainers(disabledWithoutDocker = true)
class ListingRecommendationsFlowIT extends AbstractControllerTest {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:17-alpine")
            .withEnv("POSTGRES_DB", "recommendations")
            .withEnv("POSTGRES_USER", "test")
            .withEnv("POSTGRES_PASSWORD", "test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.datasource.url",
                () -> "jdbc:postgresql://"
                        + POSTGRES.getHost()
                        + ":"
                        + POSTGRES.getMappedPort(5432)
                        + "/recommendations");
        registry.add("spring.datasource.username", () -> "test");
        registry.add("spring.datasource.password", () -> "test");
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
    }

    @Autowired
    EntityManager em;

    @Autowired
    EntityManagerFactory emf;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ListingService listingService;

    private User seller() {
        return userRepository.save(User.builder()
                .slug("fixture-" + UUID.randomUUID())
                .id(UUID.randomUUID())
                .firstName("Other")
                .lastName("Seller")
                .email(UUID.randomUUID() + "@example.com")
                .build());
    }

    @Test
    void publisherCapSelectsTheBestTwoBeforePaginationAndKeepsAccurateTotals() {
        Listing source = createTestListing("Blue linen shirt", testUser, testCity, testCategory);
        User firstSeller = seller();
        User secondSeller = seller();
        User thirdSeller = seller();
        List<Listing> firstListings = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            firstListings.add(createTestListing("Blue linen shirt", firstSeller, testCity, testCategory));
        }
        for (int i = 0; i < 3; i++) {
            createTestListing("Blue linen shirts", secondSeller, testCity, testCategory);
        }
        createTestListing("Vintage wool coat", thirdSeller, testCity, testCategory);
        em.flush();
        Timestamp newest = Timestamp.from(Instant.parse("2026-12-01T00:00:00Z"));
        Timestamp older = Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
        for (int i = 0; i < firstListings.size(); i++) {
            jdbc.update(
                    "UPDATE listings SET created_at = ? WHERE id = ?",
                    i < 2 ? newest : older,
                    firstListings.get(i).getId());
        }
        em.clear();
        List<ListingSummaryDto> all = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            PaginatedResult<ListingSummaryDto> result = listingService.getSuggestions(source.getId(), 2, page);
            assertEquals(5, result.totalElements());
            assertEquals(3, result.totalPages());
            all.addAll(result.items());
        }
        assertEquals(5, all.size());
        assertEquals(5, all.stream().map(ListingSummaryDto::getId).distinct().count());
        assertEquals(
                Set.of(firstListings.get(0).getId(), firstListings.get(1).getId()),
                all.stream()
                        .filter(item -> item.getUserId().equals(firstSeller.getId()))
                        .map(ListingSummaryDto::getId)
                        .collect(Collectors.toSet()));
        assertEquals(
                2,
                all.stream()
                        .filter(item -> item.getUserId().equals(secondSeller.getId()))
                        .count());
        assertEquals(thirdSeller.getId(), all.getLast().getUserId());
        // The dedicated publisher block still exposes every available sibling.
        assertEquals(
                3,
                listingService
                        .getPublisherListings(firstListings.getFirst().getId(), 24, 0)
                        .totalElements());
        assertTrue(listingService.getSuggestions(source.getId(), 2, 3).items().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "Blue linen shirt, Blue linen shirts, Vintage wool coat",
        "WHITE T-SHIRT, white tees, winter coat",
        "Chemise en lin bleu, Chemise en lin bleue, Bottes de pluie",
        "قميص أزرق, قميص أزرق جديد, حذاء رياضي",
        "سويت شيرت رمادي بقبعة واسعة وسحاب, سويت شيرت كحلي بسحاب وقبعة وكتابة أبركرومبي, حذاء رياضي"
    })
    void fuzzyTitleRankingSupportsNormalizationAndMultilingualTitles(String title, String close, String distant)
            throws Exception {
        Listing source = createTestListing(title, testUser, testCity, testCategory);
        // Keep location equal here to isolate multilingual title scores; tier tests cover
        // cross-city ordering.
        Listing similar = createTestListing(close, testUser, testCity, testCategory);
        createTestListing(distant, testUser, testCity, testCategory);
        em.flush();
        em.clear();
        mockMvc.perform(get("/api/listings/{id}/suggestions", source.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(similar.getId().toString()));
    }

    @Test
    void suggestionsRankFiveRelevanceTiersWithoutDuplicatesOrEntityHydration() throws Exception {
        City otherCity = cityRepository.save(
                City.builder().id(UUID.randomUUID()).name("Rabat").build());
        Category otherCategory = categoryRepository.save(Category.builder()
                .id(UUID.randomUUID())
                .code("shoes")
                .slug("shoes")
                .build());
        Listing source = createTestListing("Blue linen shirt", testUser, testCity, testCategory);
        source.setCities(new LinkedHashSet<>(List.of(testCity, otherCity)));
        listingRepository.save(source);
        Listing exact = createTestListing("Blue linen shirt", testUser, testCity, testCategory);
        exact.setCities(new LinkedHashSet<>(List.of(testCity, otherCity)));
        exact.setAssetKeys(new ArrayList<>(List.of(UUID.randomUUID(), UUID.randomUUID())));
        listingRepository.save(exact);
        Listing local = createTestListing("Vintage wool coat", testUser, otherCity, testCategory);
        City remoteCity = cityRepository.save(
                City.builder().id(UUID.randomUUID()).name("Fes").build());
        User remoteSeller = seller();
        Listing category = createTestListing("Blue linen shirt", remoteSeller, remoteCity, testCategory);
        Listing remoteFallback = createTestListing("Vintage wool coat", remoteSeller, remoteCity, testCategory);
        Listing city = createTestListing("Blue linen shirt", seller(), testCity, otherCategory);
        createTestListing("Blue linen shirt", testUser, remoteCity, otherCategory);
        for (ListingStatus status : ListingStatus.values()) {
            if (status == ListingStatus.AVAILABLE) {
                continue;
            }
            Listing hidden = createTestListing("Blue linen shirt", testUser, testCity, testCategory);
            hidden.setStatus(status);
            listingRepository.save(hidden);
        }
        em.flush();
        em.clear();
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        mockMvc.perform(get("/api/listings/{id}/suggestions", source.getId()).param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].id").value(exact.getId().toString()))
                .andExpect(jsonPath("$.items[1].id").value(category.getId().toString()))
                .andExpect(jsonPath("$.items[2].id").value(local.getId().toString()))
                .andExpect(
                        jsonPath("$.items[3].id").value(remoteFallback.getId().toString()))
                .andExpect(jsonPath("$.items[0].coverAssetKey")
                        .value(exact.getAssetKeys().getFirst().toString()))
                .andExpect(jsonPath("$.items[0].assetKeys").doesNotExist())
                .andExpect(jsonPath("$.items[0].cityNames.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(2));
        assertEquals(0, stats.getEntityLoadCount());
        assertEquals(0, stats.getCollectionLoadCount());
        assertTrue(stats.getPrepareStatementCount() <= 6, "Queries: " + stats.getPrepareStatementCount());

        mockMvc.perform(get("/api/listings/{id}/suggestions", source.getId()).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPages").value(3));
        mockMvc.perform(get("/api/listings/{id}/suggestions", source.getId())
                        .param("size", "2")
                        .param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(local.getId().toString()))
                .andExpect(
                        jsonPath("$.items[1].id").value(remoteFallback.getId().toString()))
                .andExpect(jsonPath("$.totalPages").value(3));
        mockMvc.perform(get("/api/listings/{id}/suggestions", source.getId())
                        .param("size", "2")
                        .param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(city.getId().toString()))
                .andExpect(jsonPath("$.totalPages").value(3));
    }

    @Test
    void publisherResultsArePublicAvailableOnlyNewestFirstAndExcludeSource() throws Exception {
        Listing source = createTestListing("Source", testUser, testCity, testCategory);
        Listing older = createTestListing("Older", testUser, testCity, testCategory);
        Listing newer = createTestListing("Newer", testUser, testCity, testCategory);
        Listing hidden = createTestListing("Hidden", testUser, testCity, testCategory);
        hidden.setStatus(ListingStatus.HIDDEN);
        listingRepository.save(hidden);
        User another = User.builder()
                .slug("fixture-" + UUID.randomUUID())
                .id(UUID.randomUUID())
                .firstName("Other")
                .lastName("Seller")
                .email("other@example.com")
                .build();
        userRepository.save(another);
        createTestListing("Other publisher", another, testCity, testCategory);
        em.flush();
        jdbc.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")),
                older.getId());
        jdbc.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-02T00:00:00Z")),
                newer.getId());
        em.clear();

        mockMvc.perform(get("/api/listings/{id}/publisher-listings", source.getId())
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(newer.getId().toString()))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get("/api/listings/{id}/publisher-listings", source.getId())
                        .param("size", "1")
                        .param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(older.getId().toString()))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get("/api/listings/{id}/publisher-listings", source.getId())
                        .param("page", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void emptySourcesAndInvalidPaginationAreHandledWithoutExposingHiddenListings() throws Exception {
        Listing source = createTestListing("Only listing", testUser, testCity, testCategory);
        for (String endpoint : List.of("suggestions", "publisher-listings")) {
            mockMvc.perform(get("/api/listings/{id}/" + endpoint, source.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty())
                    .andExpect(jsonPath("$.totalPages").value(0));
            mockMvc.perform(get("/api/listings/{id}/" + endpoint, UUID.randomUUID()))
                    .andExpect(status().isNotFound());
            for (String size : List.of("0", "25")) {
                mockMvc.perform(get("/api/listings/{id}/" + endpoint, source.getId())
                                .param("size", size))
                        .andExpect(status().isBadRequest());
            }
            mockMvc.perform(get("/api/listings/{id}/" + endpoint, source.getId())
                            .param("page", "-1"))
                    .andExpect(status().isBadRequest());
        }
        PaginatedResult<ListingSummaryDto> emptyPage = listingService.getSuggestions(source.getId(), 2, 1);
        assertEquals(0, emptyPage.totalElements());
        assertEquals(0, emptyPage.totalPages());
        assertTrue(emptyPage.items().isEmpty());
        source.setStatus(ListingStatus.PENDING);
        listingRepository.saveAndFlush(source);
        for (String endpoint : List.of("suggestions", "publisher-listings")) {
            mockMvc.perform(get("/api/listings/{id}/" + endpoint, source.getId()))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void suggestionsWithoutCitiesFallBackToCategoryAndBreakTiesById() throws Exception {
        Listing source = createTestListing("قميص أزرق", testUser, testCity, testCategory);
        source.setCities(new LinkedHashSet<>());
        listingRepository.save(source);
        Listing first = createTestListing("قميص أزرق", testUser, testCity, testCategory);
        Listing second = createTestListing("قميص أزرق", testUser, testCity, testCategory);
        em.flush();
        Timestamp timestamp = Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
        jdbc.update("UPDATE listings SET created_at = ? WHERE id IN (?, ?)", timestamp, first.getId(), second.getId());
        UUID higher =
                first.getId().toString().compareTo(second.getId().toString()) > 0 ? first.getId() : second.getId();
        mockMvc.perform(get("/api/listings/{id}/suggestions", source.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(higher.toString()));
    }
}
