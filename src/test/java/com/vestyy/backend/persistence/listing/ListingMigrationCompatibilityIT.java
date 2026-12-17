package com.vestyy.backend.persistence.listing;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class ListingMigrationCompatibilityIT {
    private static final String ORIGINAL_CHECKSUM = "9:dc3a9c371170141a77406205ceb762d8";
    private static final String CHANGESET_ID = "listing-recommendations-postgresql";

    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:17-alpine")
            .withEnv("POSTGRES_DB", "migrations")
            .withEnv("POSTGRES_USER", "test")
            .withEnv("POSTGRES_PASSWORD", "test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    @Test
    void pendingChangesetReusesAnExistingFunctionAndPublisherIndex() throws Exception {
        verifyUpgrade(false, false);
    }

    @Test
    void releasedChecksumRemainsValidWithoutRerunningTheChangeset() throws Exception {
        verifyUpgrade(true, false);
    }

    @Test
    void followupChangesetUpdatesAStaleFunctionWhenTheOriginalIsAlreadyApplied() throws Exception {
        verifyUpgrade(true, true);
    }

    private void verifyUpgrade(boolean alreadyRecorded, boolean staleFunction) throws Exception {
        String schema = "migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/migrations";
        try (Connection connection = DriverManager.getConnection(url, "test", "test")) {
            try (Statement sql = connection.createStatement()) {
                sql.execute("CREATE SCHEMA " + schema);
                // Keep trusted extension functions in public, shared by isolated test schemas.
                sql.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public");
                sql.execute("CREATE EXTENSION IF NOT EXISTS fuzzystrmatch WITH SCHEMA public");
            }
            try (Liquibase liquibase = new Liquibase(
                    "db/changelog/db.changelog-master.yaml",
                    new ClassLoaderResourceAccessor(),
                    new JdbcConnection(connection))) {
                liquibase.getDatabase().setDefaultSchemaName(schema);
                try (Statement sql = connection.createStatement()) {
                    sql.execute("SET search_path TO " + schema + ", public");
                }
                liquibase.update(new Contexts());
                long functionOid =
                        objectOid(connection, "SELECT 'listing_title_similarity(text,text)'::regprocedure::oid");
                long indexOid = objectOid(connection, "SELECT 'idx_listing_available_publisher'::regclass::oid");
                try (Statement sql = connection.createStatement()) {
                    if (alreadyRecorded) {
                        sql.executeUpdate("UPDATE databasechangelog SET md5sum ="
                                + " '9:57732c7cf0f2e24bf8308634cd7275f6' WHERE id ="
                                + " 'icu-listing-normalized-text'");
                        sql.executeUpdate("UPDATE databasechangelog SET md5sum = '"
                                + ORIGINAL_CHECKSUM
                                + "' WHERE id = '"
                                + CHANGESET_ID
                                + "'");
                        sql.executeUpdate("UPDATE databasechangelog SET md5sum ="
                                + " '9:b9b041a417ee49aebf2c8ed255a2e3df' WHERE id ="
                                + " 'listing-search-normalization-v2'");
                        sql.executeUpdate(
                                "DELETE FROM databasechangelog WHERE id =" + " 'listing-search-normalization-v3'");
                    } else {
                        // Reproduce the reported startup state: objects exist, but the changeset is
                        // pending.
                        sql.executeUpdate("DELETE FROM databasechangelog WHERE id = '" + CHANGESET_ID + "'");
                    }
                }
                if (staleFunction) {
                    try (Statement sql = connection.createStatement()) {
                        sql.execute("CREATE OR REPLACE FUNCTION listing_title_similarity(text, text)"
                                + " RETURNS real LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS"
                                + " 'SELECT 0::real'");
                        sql.executeUpdate(
                                "DELETE FROM databasechangelog WHERE id =" + " 'refresh-listing-title-similarity'");
                    }
                }
                connection.commit();
                liquibase.validate();
                liquibase.update(new Contexts());
                liquibase.update(new Contexts());
                try (Statement sql = connection.createStatement();
                        ResultSet result = sql.executeQuery(
                                "SELECT listing_title_similarity('White tee', 'white" + " t-shirt')")) {
                    assertTrue(result.next());
                    assertEquals(1.0, result.getDouble(1), 0.000001);
                }
                if (alreadyRecorded) {
                    try (Statement sql = connection.createStatement();
                            ResultSet rows = sql.executeQuery("SELECT md5sum FROM databasechangelog WHERE id ="
                                    + " 'listing-search-normalization-v2'")) {
                        assertTrue(rows.next());
                        assertEquals("9:b9b041a417ee49aebf2c8ed255a2e3df", rows.getString(1));
                    }
                    try (Statement sql = connection.createStatement();
                            ResultSet rows = sql.executeQuery("SELECT count(*) FROM databasechangelog WHERE id ="
                                    + " 'listing-search-normalization-v3'")) {
                        assertTrue(rows.next());
                        assertEquals(1, rows.getInt(1));
                    }
                }
                assertEquals(
                        functionOid,
                        objectOid(connection, "SELECT 'listing_title_similarity(text,text)'::regprocedure::oid"));
                assertEquals(
                        indexOid, objectOid(connection, "SELECT 'idx_listing_available_publisher'::regclass::oid"));
                try (Statement sql = connection.createStatement();
                        ResultSet rows = sql.executeQuery(
                                "SELECT count(*) FROM databasechangelog WHERE id = '" + CHANGESET_ID + "'")) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1));
                }
            }
        }
    }

    private long objectOid(Connection connection, String query) throws Exception {
        try (Statement sql = connection.createStatement();
                ResultSet result = sql.executeQuery(query)) {
            assertTrue(result.next());
            return result.getLong(1);
        }
    }
}
