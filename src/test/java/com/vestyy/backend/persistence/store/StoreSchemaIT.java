package com.vestyy.backend.persistence.store;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Exercise store migrations on the deployed database engine. */
@Testcontainers(disabledWithoutDocker = true)
class StoreSchemaIT {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:17-alpine")
            .withEnv("POSTGRES_DB", "stores")
            .withEnv("POSTGRES_USER", "test")
            .withEnv("POSTGRES_PASSWORD", "test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    private Connection connection;
    private Liquibase liquibase;
    private String schema;
    private UUID ownerId;
    private UUID memberId;
    private UUID storeId;

    @BeforeEach
    void createFreshSchema() throws Exception {
        schema = "store_schema_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/stores";
        connection = DriverManager.getConnection(url, "test", "test");
        try (Statement sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
            sql.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public");
            sql.execute("CREATE EXTENSION IF NOT EXISTS fuzzystrmatch WITH SCHEMA public");
            sql.execute("SET search_path TO " + schema + ", public");
        }
        liquibase = new Liquibase(
                "db/changelog/db.changelog-master.yaml",
                new ClassLoaderResourceAccessor(),
                new JdbcConnection(connection));
        liquibase.getDatabase().setDefaultSchemaName(schema);
        liquibase.update(new Contexts());
        // A rejected insert must not abort the transaction for subsequent assertions.
        connection.setAutoCommit(true);
        ownerId = user("owner", "PRO");
        memberId = user("member", "REGULAR");
        storeId = UUID.randomUUID();
        execute(
                "insert into stores (id,owner_id,slug,shop_name,created_at,updated_at) values"
                        + " (?,?,'test-store','Test store',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                storeId,
                ownerId);
    }

    @AfterEach
    void closeDatabase() throws Exception {
        if (liquibase != null) {
            liquibase.close();
        } else if (connection != null) {
            connection.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"OWNER", "MANAGER"})
    void supportsEachStorePermissionType(String type) throws Exception {
        UUID userId = "OWNER".equals(type) ? ownerId : memberId;
        grant(userId, "STORE", type);
        try (PreparedStatement sql = connection.prepareStatement(
                "select resource_id, resource_type, permission_type from permissions where" + " user_id = ?")) {
            sql.setObject(1, userId);
            try (ResultSet rows = sql.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(storeId, rows.getObject("resource_id", UUID.class));
                assertEquals("STORE", rows.getString("resource_type"));
                assertEquals(type, rows.getString("permission_type"));
                assertFalse(rows.next());
            }
        }
    }

    @Test
    void permissionConstraintsRejectDuplicateGrantsInvalidTypesAndUnknownUsers() throws Exception {
        grant(memberId, "STORE", "MANAGER");
        SQLException duplicate = assertThrows(SQLException.class, () -> grant(memberId, "STORE", "MANAGER"));
        assertEquals("23505", duplicate.getSQLState());
        SQLException invalidType = assertThrows(SQLException.class, () -> grant(ownerId, "STORE", "ADMIN"));
        assertEquals("23514", invalidType.getSQLState());
        SQLException invalidResource = assertThrows(SQLException.class, () -> grant(ownerId, "USER", "MANAGER"));
        assertEquals("23514", invalidResource.getSQLState());
        SQLException unknownUser = assertThrows(SQLException.class, () -> grant(UUID.randomUUID(), "STORE", "MANAGER"));
        assertEquals("23503", unknownUser.getSQLState());
        assertEquals(1, count("select count(*) from permissions"));
    }

    @Test
    void deletingACreatorClearsAttributionAndPermissionsButPreservesStoreListings() throws Exception {
        grant(memberId, "STORE", "MANAGER");
        UUID categoryId = UUID.randomUUID();
        UUID listingId = UUID.randomUUID();
        execute("insert into categories (id,code,slug) values (?,'test_tops','test-tops')", categoryId);
        execute("""
                insert into listings (id,title,description,normalized_title,normalized_description,price,condition,status,quantity,
                    user_id,store_id,category_id,created_at,updated_at)
                values (?,'Team item','Description','team item','description',100,'GOOD','AVAILABLE',1,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, listingId, memberId, storeId, categoryId);
        execute("delete from users where id = ?", memberId);
        assertEquals(0, count("select count(*) from permissions"));
        assertEquals(1, count("select count(*) from stores"));
        try (PreparedStatement sql =
                connection.prepareStatement("select l.user_id,l.store_id,s.owner_id from listings l join stores s on"
                        + " s.id=l.store_id where l.id=?")) {
            sql.setObject(1, listingId);
            try (ResultSet rows = sql.executeQuery()) {
                assertTrue(rows.next());
                assertNull(rows.getObject("user_id"));
                assertEquals(storeId, rows.getObject("store_id", UUID.class));
                assertEquals(ownerId, rows.getObject("owner_id", UUID.class));
            }
        }
    }

    @Test
    void reapplyingChangelogsPreservesStoreAndPermissionData() throws Exception {
        grant(ownerId, "STORE", "OWNER");
        grant(memberId, "STORE", "MANAGER");
        int changes = count("select count(*) from databasechangelog");
        liquibase.validate();
        liquibase.update(new Contexts());
        connection.setAutoCommit(true);
        assertEquals(changes, count("select count(*) from databasechangelog"));
        assertEquals(1, count("select count(*) from stores where shop_name='Test store'"));
        assertEquals(2, count("select count(*) from permissions"));
        for (String column : new String[] {"owner_user_id", "created_by_user_id"}) {
            try (ResultSet columns = connection.getMetaData().getColumns(null, schema, "listings", column)) {
                assertFalse(columns.next(), column + " must not duplicate listing ownership");
            }
        }
    }

    @Test
    void upgradingPersonalSchemaPreservesExistingUsersListingsAndMigrationHistory() throws Exception {
        int featureChanges = count("SELECT COUNT(*) FROM databasechangelog WHERE orderexecuted >="
                + " (SELECT orderexecuted FROM databasechangelog WHERE id='add-user-account-type')");
        liquibase.rollback(featureChanges, "");
        connection.setAutoCommit(true);
        UUID categoryId = UUID.fromString("65aeaf07-a302-5175-be2d-950d4b5142b3");
        UUID listingId = UUID.randomUUID();
        assertEquals(1, count("SELECT COUNT(*) FROM categories WHERE id='" + categoryId + "' AND name='Femme'"));
        execute("""
                INSERT INTO listings (id,title,description,normalized_title,normalized_description,price,
                    condition,status,quantity,user_id,category_id,created_at,updated_at)
                VALUES (?,'Personal item',NULL,'personal item','',100,'GOOD','AVAILABLE',1,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, listingId, ownerId, categoryId);
        String oldHistory;
        try (Statement sql = connection.createStatement();
                ResultSet rows = sql.executeQuery(
                        "SELECT string_agg(id || ':' || author || ':' || md5sum, ',' ORDER BY orderexecuted)"
                                + " FROM databasechangelog")) {
            assertTrue(rows.next());
            oldHistory = rows.getString(1);
        }
        liquibase.validate();
        liquibase.update(new Contexts());
        connection.setAutoCommit(true);
        assertEquals(2, count("SELECT COUNT(*) FROM users WHERE account_type='REGULAR'"));
        assertEquals(
                1,
                count("SELECT COUNT(*) FROM listings WHERE store_id IS NULL AND user_id='" + ownerId
                        + "' AND description IS NULL"));
        try (Statement sql = connection.createStatement();
                ResultSet rows = sql.executeQuery(
                        "SELECT string_agg(id || ':' || author || ':' || md5sum, ',' ORDER BY orderexecuted)"
                                + " FROM databasechangelog WHERE orderexecuted <"
                                + " (SELECT orderexecuted FROM databasechangelog WHERE id='add-user-account-type')")) {
            assertTrue(rows.next());
            assertEquals(oldHistory, rows.getString(1));
        }
    }

    @Test
    void oneOwnerCanHaveMultipleStoresWithIndependentPermissions() throws Exception {
        UUID secondStore = UUID.randomUUID();
        execute(
                "INSERT INTO stores (id,owner_id,slug,shop_name,created_at,updated_at) VALUES"
                        + " (?,?,'second-store','Second store',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                secondStore,
                ownerId);
        grant(ownerId, "STORE", "OWNER");
        execute(
                "INSERT INTO permissions"
                        + " (id,user_id,resource_type,resource_id,permission_type,created_at) VALUES"
                        + " (?,?,'STORE',?,'OWNER',CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                ownerId,
                secondStore);
        assertEquals(2, count("SELECT COUNT(*) FROM stores"));
        assertEquals(2, count("SELECT COUNT(*) FROM permissions"));
    }

    private UUID user(String name, String accountType) throws Exception {
        UUID id = UUID.randomUUID();
        execute(
                "insert into users (id,first_name,last_name,email,slug,account_type) values" + " (?,?,'User',?,?,?)",
                id,
                name,
                name + "@example.com",
                name,
                accountType);
        return id;
    }

    private void grant(UUID userId, String resourceType, String type) throws Exception {
        execute(
                "insert into permissions"
                        + " (id,user_id,resource_type,resource_id,permission_type,created_at) values"
                        + " (?,?,?,?,?,CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                userId,
                resourceType,
                storeId,
                type);
    }

    private void execute(String statement, Object... parameters) throws Exception {
        try (PreparedStatement sql = connection.prepareStatement(statement)) {
            for (int index = 0; index < parameters.length; index++) {
                sql.setObject(index + 1, parameters[index]);
            }
            sql.executeUpdate();
        }
    }

    private int count(String statement) throws SQLException {
        try (Statement sql = connection.createStatement();
                ResultSet rows = sql.executeQuery(statement)) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }
}
