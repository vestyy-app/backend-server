package com.vestyy.backend.flow.listing;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.migration.listing.BackfillListingSearchText;
import com.vestyy.backend.migration.listing.NormalizeListingSearchText;
import com.vestyy.backend.service.listing.ListingNormalizationService;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.change.Change;
import liquibase.change.core.RawSQLChange;
import liquibase.changelog.ChangeLogParameters;
import liquibase.changelog.ChangeSet;
import liquibase.changelog.DatabaseChangeLog;
import liquibase.database.core.PostgresDatabase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Transactional
@Testcontainers(disabledWithoutDocker = true)
class ListingSearchRankingFlowIT extends AbstractControllerTest {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:17-alpine")
            .withEnv("POSTGRES_DB", "search")
            .withEnv("POSTGRES_USER", "test")
            .withEnv("POSTGRES_PASSWORD", "test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.datasource.url",
                () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/search");
        registry.add("spring.datasource.username", () -> "test");
        registry.add("spring.datasource.password", () -> "test");
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
    }

    @Autowired
    EntityManager em;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ListingNormalizationService normalization;

    @Test
    void ranksExactAboveTypoAndPhoneticMatchesWithoutLettingRecencyAdmitUnrelatedListings() throws Exception {
        Listing exact = listing("Phone");
        Listing fuzzy = listing("Phonex");
        Listing phonetic = listing("Fone");
        listing("Vintage wool coat");
        em.flush();
        jdbc.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(365, ChronoUnit.DAYS)),
                exact.getId());
        em.clear();

        mockMvc.perform(get("/api/listings/search").param("query", "phone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.items[0].id").value(exact.getId().toString()))
                // Signals combine: the sound-alike can outrank a typo that has no phonetic match.
                .andExpect(jsonPath("$.items[1].id").value(phonetic.getId().toString()))
                .andExpect(jsonPath("$.items[2].id").value(fuzzy.getId().toString()));
    }

    @Test
    void filtersAndCountsApplyToFuzzyCandidatesBeforePagination() throws Exception {
        City remote = cityRepository.save(
                City.builder().id(UUID.randomUUID()).name("Rabat").build());
        Listing first = listing("Sneakers");
        Listing second = listing("Sneaker");
        createTestListing("Sneakers", testUser, remote, testCategory);
        Listing hidden = listing("Sneakers");
        hidden.setStatus(ListingStatus.HIDDEN);
        listingRepository.save(hidden);
        em.flush();
        // Singular/plural aliases now share text scores; fix recency for stable pagination.
        jdbc.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)),
                second.getId());

        for (int page = 0; page < 2; page++) {
            mockMvc.perform(get("/api/listings/search")
                            .param("query", "sneekers")
                            .param("cityIds", testCity.getId().toString())
                            .param("size", "1")
                            .param("page", String.valueOf(page)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.totalPages").value(2))
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id")
                            .value(
                                    page == 0
                                            ? first.getId().toString()
                                            : second.getId().toString()));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "Écharpe bleue, echarpe",
        "WHITE T-SHIRT, white tee",
        "قميص أزرق, قميص",
        "Leather jacket, lether jaket",
        "Straße ﬂeur, strasse fleur",
        "قَـمِيص أَزْرَق, قميص ازرق"
    })
    void supportsAccentsAliasesArabicAndMultiwordTypos(String title, String query) throws Exception {
        Listing match = listing(title);
        listing("Unrelated vintage trousers");
        em.flush();
        mockMvc.perform(get("/api/listings/search").param("query", query))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(match.getId().toString()));
    }

    @Test
    void requiresEveryQueryWordAndSearchesAcrossTitleAndDescription() throws Exception {
        Listing match = listing("Jacket");
        match.setDescription("Lined with wool");
        listingRepository.save(match);
        listing("Jacket");
        em.flush();
        mockMvc.perform(get("/api/listings/search").param("query", "wool jacket"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(match.getId().toString()));

        match.setDescription(null);
        listingRepository.saveAndFlush(match);
        mockMvc.perform(get("/api/listings/search").param("query", "wool jacket"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void phoneticsNeverMatchEmptyCodesForUnsupportedScripts() throws Exception {
        listing("قميص أزرق");
        listing("Vintage wool coat");
        em.flush();
        assertEquals(
                0.0,
                jdbc.queryForObject(
                        "SELECT listing_normalized_phonetic_score(?, ?)", Double.class, "قميص أزرق", "كلمةغيرموجودة"));
        mockMvc.perform(get("/api/listings/search").param("query", "كلمةغيرموجودة"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void newerResultsWinWhenTextRelevanceIsIdentical() throws Exception {
        Listing old = listing("Blue linen shirt");
        Listing recent = listing("Blue linen shirt");
        em.flush();
        jdbc.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(90, ChronoUnit.DAYS)),
                old.getId());
        em.clear();
        mockMvc.perform(get("/api/listings/search").param("query", "blue linen"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(recent.getId().toString()))
                .andExpect(jsonPath("$.items[1].id").value(old.getId().toString()));
    }

    @Test
    void blankQueriesRemainNewestFirstAndPunctuationDoesNotMatchEverything() throws Exception {
        Listing old = listing("Phone");
        Listing recent = listing("Wool coat");
        em.flush();
        jdbc.update(
                "UPDATE listings SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(90, ChronoUnit.DAYS)),
                old.getId());
        em.clear();
        mockMvc.perform(get("/api/listings/search").param("query", "  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].id").value(recent.getId().toString()));
        mockMvc.perform(get("/api/listings/search").param("query", "%_!"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void storedVectorNormalizesInsertsAndRefreshesTitleAndDescriptionOnEdits() {
        Listing listing = listing("Écharpe bleue");
        listing.setDescription("Doublure en laine");
        listingRepository.saveAndFlush(listing);
        assertTrue(storedMatch(listing.getId(), "echarpe", true));
        assertTrue(storedMatch(listing.getId(), "laine", false));
        assertFalse(storedMatch(listing.getId(), "laine", true));

        listing.setTitle("Bottes neuves");
        listing.setDescription("Cuir véritable");
        listingRepository.saveAndFlush(listing);
        assertTrue(storedMatch(listing.getId(), "bottes", true));
        assertTrue(storedMatch(listing.getId(), "veritable", false));
        assertFalse(storedMatch(listing.getId(), "echarpe", false));
        assertFalse(storedMatch(listing.getId(), "laine", false));

        listing.setDescription(null);
        listingRepository.saveAndFlush(listing);
        assertTrue(storedMatch(listing.getId(), "bottes", true));
        assertFalse(storedMatch(listing.getId(), "veritable", false));
    }

    @Test
    void vectorMigrationBackfillsExistingRowsAndRollbackRestoresThePreviousExpression() throws Exception {
        executeInlineVectorMigration(true);
        Listing listing = listing("Écharpe bleue");
        listing.setDescription("Laine légère");
        listingRepository.saveAndFlush(listing);
        assertFalse(storedMatch(listing.getId(), "echarpe", true));

        executeInlineVectorMigration(false);
        assertTrue(storedMatch(listing.getId(), "echarpe", true));
        assertTrue(storedMatch(listing.getId(), "legere", false));
        assertSearchVectorIndexExists();

        executeInlineVectorMigration(true);
        assertFalse(storedMatch(listing.getId(), "echarpe", true));
        assertSearchVectorIndexExists();
    }

    @Test
    void persistenceNormalizesCompatibilityFormsAndPreservesDisplayText() throws Exception {
        Listing listing = listing("Straße ﬂeur ＴＥＥ");
        listing.setDescription("قَـمِيص أَزْرَق");
        listingRepository.saveAndFlush(listing);
        assertEquals(
                "strasse fleur tshirt",
                jdbc.queryForObject(
                        "SELECT normalized_title FROM listings WHERE id = ?", String.class, listing.getId()));
        assertEquals(
                "shirt blue",
                jdbc.queryForObject(
                        "SELECT normalized_description FROM listings WHERE id = ?", String.class, listing.getId()));
        assertEquals("Straße ﬂeur ＴＥＥ", listing.getTitle());
        assertEquals("قَـمِيص أَزْرَق", listing.getDescription());
        assertTrue(storedMatch(listing.getId(), "strasse", true));
        assertTrue(storedMatch(listing.getId(), "قميص ازرق", false));
        mockMvc.perform(get("/api/listings/search").param("query", "STRASSE FLEUR tee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].title").value("Straße ﬂeur ＴＥＥ"))
                .andExpect(jsonPath("$.items[0].normalizedTitle").doesNotExist())
                .andExpect(jsonPath("$.items[0].normalizedDescription").doesNotExist());
    }

    @Test
    void javaBackfillNormalizesMoreThanOneBatchAndRefreshesStoredVectors() throws Exception {
        Listing source = listing("Straße ﬂeur ＴＥＥ");
        source.setDescription("قَـمِيص أَزْرَق");
        listingRepository.saveAndFlush(source);
        List<Object[]> batch = new ArrayList<>();
        for (int i = 0; i < 501; i++) {
            batch.add(new Object[] {UUID.randomUUID(), source.getId()});
        }
        jdbc.batchUpdate("""
                INSERT INTO listings (id, title, description, price, status, quantity, condition,
                    user_id, category_id, created_at, updated_at, normalized_title, normalized_description)
                SELECT ?, title, description, price, status, quantity, condition,
                    user_id, category_id, created_at, updated_at, '', '' FROM listings WHERE id = ?
                """, batch);
        PostgresDatabase database = new PostgresDatabase();
        database.setConnection(
                new JdbcConnection(DataSourceUtils.getConnection(Objects.requireNonNull(jdbc.getDataSource()))));
        new NormalizeListingSearchText().execute(database);
        assertEquals(502, jdbc.queryForObject("""
                        SELECT count(*) FROM listings
                        WHERE normalized_title = 'strasse fleur tshirt' AND normalized_description = 'قميص ازرق'
                            AND search_vector @@ plainto_tsquery('pg_catalog.simple', 'strasse قميص')
                        """, Integer.class));
    }

    @ParameterizedTest
    @CsvSource({
        "جلابة زرقاء, blue djellaba", "Pantalon noir, black trousers", "9amija zre9, chemise bleue",
        "سبرديلة بيضاء, white sneakers", "Sac à dos, حقيبة ظهر", "قفطان أخضر, green kaftan",
        "حقيبة سفر كحلية, navy suitcase", "بزطام جلد, portefeuille en cuir", "زربية حمراء, red rug",
        "طبسيل, assiette", "Polo bleu marine, بولو كحلي", "كتاب اطفال, children book"
    })
    void searchesAcrossLanguagesUsingSharedFashionAliases(String title, String query) throws Exception {
        Listing match = listing(title);
        mockMvc.perform(get("/api/listings/search").param("query", query))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(match.getId().toString()))
                .andExpect(jsonPath("$.items[0].title").value(title));
    }

    @Test
    void backfillUsesMigrationDictionaryAndRollbackRestoresThePreviousSnapshot() throws Exception {
        Listing match = listing("جلابة زرقاء");
        match.setDescription("صوف");
        listingRepository.saveAndFlush(match);
        String updatedAt =
                jdbc.queryForObject("SELECT updated_at::text FROM listings WHERE id = ?", String.class, match.getId());
        jdbc.update(
                "UPDATE listings SET normalized_title = ?, normalized_description = ? WHERE id = ?",
                "جلابة زرقاء",
                "صوف",
                match.getId());
        PostgresDatabase database = new PostgresDatabase();
        database.setConnection(
                new JdbcConnection(DataSourceUtils.getConnection(Objects.requireNonNull(jdbc.getDataSource()))));
        BackfillListingSearchText backfill = new BackfillListingSearchText();
        backfill.setAliasesResource("/search/listing-search-aliases-v2.tsv");
        backfill.execute(database);
        backfill.execute(database);
        assertEquals(
                "djellaba blue",
                jdbc.queryForObject("SELECT normalized_title FROM listings WHERE id = ?", String.class, match.getId()));
        assertEquals(
                "wool",
                jdbc.queryForObject(
                        "SELECT normalized_description FROM listings WHERE id = ?", String.class, match.getId()));
        assertTrue(storedMatch(match.getId(), "blue djellaba", true));
        assertEquals(
                "جلابة زرقاء",
                jdbc.queryForObject("SELECT title FROM listings WHERE id = ?", String.class, match.getId()));
        assertEquals(
                updatedAt,
                jdbc.queryForObject("SELECT updated_at::text FROM listings WHERE id = ?", String.class, match.getId()));
        backfill.setAliasesResource("/search/listing-search-aliases-v1.tsv");
        backfill.execute(database);
        assertEquals(
                "جلابة زرقاء",
                jdbc.queryForObject("SELECT normalized_title FROM listings WHERE id = ?", String.class, match.getId()));
        assertEquals(
                "صوف",
                jdbc.queryForObject(
                        "SELECT normalized_description FROM listings WHERE id = ?", String.class, match.getId()));
    }

    @Test
    void expandedDictionaryBackfillUpgradesExistingValuesAndSupportsRollback() throws Exception {
        Listing match = listing("حقيبة سفر كحلية");
        em.flush();
        PostgresDatabase database = new PostgresDatabase();
        database.setConnection(
                new JdbcConnection(DataSourceUtils.getConnection(Objects.requireNonNull(jdbc.getDataSource()))));
        BackfillListingSearchText backfill = new BackfillListingSearchText();
        backfill.setAliasesResource("/search/listing-search-aliases-v2.tsv");
        backfill.execute(database);
        String previous =
                jdbc.queryForObject("SELECT normalized_title FROM listings WHERE id = ?", String.class, match.getId());
        assertEquals("bag سفر كحلية", previous);
        backfill.setAliasesResource("/search/listing-search-aliases-v3.tsv");
        backfill.execute(database);
        assertEquals(
                "suitcase navy",
                jdbc.queryForObject("SELECT normalized_title FROM listings WHERE id = ?", String.class, match.getId()));
        assertTrue(storedMatch(match.getId(), "navy suitcase", true));
        assertEquals(
                "حقيبة سفر كحلية",
                jdbc.queryForObject("SELECT title FROM listings WHERE id = ?", String.class, match.getId()));
        backfill.setAliasesResource("/search/listing-search-aliases-v2.tsv");
        backfill.execute(database);
        assertEquals(
                previous,
                jdbc.queryForObject("SELECT normalized_title FROM listings WHERE id = ?", String.class, match.getId()));
    }

    private boolean storedMatch(UUID id, String term, boolean titleOnly) {
        String vector = titleOnly ? "ts_filter(search_vector, '{A}')" : "search_vector";
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT " + vector + " @@ plainto_tsquery('pg_catalog.simple', ?) FROM listings WHERE" + " id = ?",
                Boolean.class,
                normalization.normalize(term),
                id));
    }

    private void executeInlineVectorMigration(boolean rollback) throws Exception {
        String path = "db/changelog/domains/listings.yaml";
        try (ClassLoaderResourceAccessor resources = new ClassLoaderResourceAccessor()) {
            DatabaseChangeLog changelog = ChangeLogParserFactory.getInstance()
                    .getParser(path, resources)
                    .parse(path, new ChangeLogParameters(), resources);
            ChangeSet changeSet = changelog.getChangeSets().stream()
                    .filter(change -> "icu-stored-listing-search".equals(change.getId()))
                    .findFirst()
                    .orElseThrow();
            List<Change> changes = rollback ? changeSet.getRollback().getChanges() : changeSet.getChanges();
            for (Change change : changes) {
                if (change instanceof RawSQLChange sql && !sql.getSql().startsWith("DROP FUNCTION")) {
                    jdbc.execute(sql.getSql());
                }
            }
        }
    }

    private void assertSearchVectorIndexExists() {
        String definition = jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'listings' "
                        + "AND indexname = 'idx_listings_search_vector'",
                String.class);
        assertNotNull(definition);
        assertTrue(definition.contains("USING gin (search_vector)"));
    }

    private Listing listing(String title) {
        Listing listing = createTestListing(title, testUser, testCity, testCategory);
        listing.setDescription(null);
        return listingRepository.save(listing);
    }
}
