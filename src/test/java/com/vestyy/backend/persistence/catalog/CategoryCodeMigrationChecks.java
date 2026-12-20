package com.vestyy.backend.persistence.catalog;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

abstract class CategoryCodeMigrationChecks {
    static final String WOMEN = "65aeaf07-a302-5175-be2d-950d4b5142b3";
    static final String DRESSES = "d0b99ed7-fac8-521e-b512-2832dbe9f174";
    static final String ACCESSORIES = "1b49aae4-1f31-4b14-a99a-0a8993480c1f";
    Connection connection;
    Liquibase liquibase;

    abstract Connection openConnection() throws SQLException;

    @BeforeEach
    void open() throws Exception {
        connection = openConnection();
        liquibase = new Liquibase(
                "db/changelog/db.changelog-master.yaml",
                new ClassLoaderResourceAccessor(),
                new JdbcConnection(connection));
    }

    @AfterEach
    void close() throws Exception {
        if (liquibase != null) liquibase.close();
        else if (connection != null) connection.close();
    }

    void legacySchema() throws Exception {
        int previousChanges = liquibase.getDatabaseChangeLog().getChangeSets().size() - 1;
        liquibase.update(previousChanges, "");
    }

    void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    String scalar(String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getString(1);
        }
    }

    @Test
    void freshCatalogHasOnlyMachineIdentifiersAndReapplicationIsSafe() throws Exception {
        liquibase.update(new Contexts());
        connection.setAutoCommit(true);
        assertEquals("53", scalar("SELECT COUNT(*) FROM categories"));
        assertEquals("5", scalar("SELECT COUNT(*) FROM categories WHERE parent_id IS NULL"));
        assertEquals("7", scalar("SELECT COUNT(*) FROM categories WHERE code LIKE 'beauty_%'"));
        assertEquals(
                "youssef",
                scalar("SELECT author FROM databasechangelog WHERE id = 'category-english-codes-and-slugs'"));
        assertThrows(SQLException.class, () -> scalar("SELECT name FROM categories"));
        assertThrows(SQLException.class, () -> scalar("SELECT description FROM categories"));
        liquibase.update(new Contexts());
        assertEquals("53", scalar("SELECT COUNT(*) FROM categories"));
        assertEquals("3", scalar("SELECT COUNT(*) FROM categories WHERE slug = 'shoes'"));
        connection.setAutoCommit(true);
        assertThrows(
                SQLException.class,
                () -> execute(
                        "INSERT INTO categories (id,code,slug) VALUES ('00000000-0000-0000-0000-000000000021','women','another')"));
        assertThrows(
                SQLException.class,
                () -> execute(
                        "INSERT INTO categories (id,code,slug,parent_id) VALUES ('00000000-0000-0000-0000-000000000022','duplicate_dresses','dresses','"
                                + WOMEN + "')"));
        assertThrows(
                SQLException.class,
                () -> execute(
                        "INSERT INTO categories (id,code,slug) VALUES ('00000000-0000-0000-0000-000000000023','French Name','bad_slug')"));
        assertThrows(
                SQLException.class,
                () -> execute(
                        "INSERT INTO categories (id,code,slug) VALUES ('00000000-0000-0000-0000-000000000024','missing_slug',NULL)"));
    }

    @Test
    void upgradePreservesExistingIdsRelationshipsAndImagesIncludingLegacyBranch() throws Exception {
        legacySchema();
        execute("INSERT INTO categories (id,name,image) VALUES ('" + WOMEN + "','Femme','custom-cover')");
        execute("INSERT INTO categories (id,name,parent_id) VALUES ('" + DRESSES + "','Robes','" + WOMEN + "')");
        execute("INSERT INTO categories (id,name) VALUES ('" + ACCESSORIES + "','Accessoires')");
        execute(
                "INSERT INTO users (id,first_name,last_name,email,slug) VALUES ('00000000-0000-0000-0000-000000000001','Test','User','migration@test.local','migration-user')");
        execute(
                "INSERT INTO listings (id,title,description,normalized_title,normalized_description,price,condition,status,quantity,user_id,category_id,created_at,updated_at) VALUES ('00000000-0000-0000-0000-000000000002','Dress','','dress','',10,'GOOD','AVAILABLE',1,'00000000-0000-0000-0000-000000000001','"
                        + DRESSES + "',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        execute(
                "INSERT INTO user_preferences (id,user_id,category_id) VALUES ('00000000-0000-0000-0000-000000000003','00000000-0000-0000-0000-000000000001','"
                        + DRESSES + "')");
        liquibase.update(new Contexts());
        assertEquals("54", scalar("SELECT COUNT(*) FROM categories"));
        assertEquals("women_dresses", scalar("SELECT code FROM categories WHERE id = '" + DRESSES + "'"));
        assertEquals(
                WOMEN,
                scalar("SELECT parent_id FROM categories WHERE id = '" + DRESSES + "'")
                        .toLowerCase());
        assertEquals("custom-cover", scalar("SELECT image FROM categories WHERE id = '" + WOMEN + "'"));
        assertEquals("accessories", scalar("SELECT code FROM categories WHERE id = '" + ACCESSORIES + "'"));
        assertEquals(DRESSES, scalar("SELECT category_id FROM listings").toLowerCase());
        assertEquals(DRESSES, scalar("SELECT category_id FROM user_preferences").toLowerCase());
        assertNull(scalar("SELECT size_group_id FROM categories WHERE id = '" + DRESSES + "'"));
        liquibase.rollback(1, "");
        assertEquals("Robes", scalar("SELECT name FROM categories WHERE id = '" + DRESSES + "'"));
        assertEquals(DRESSES, scalar("SELECT category_id FROM listings").toLowerCase());
        liquibase.update(new Contexts());
        assertEquals("54", scalar("SELECT COUNT(*) FROM categories"));
    }

    @Test
    void unknownCategoryHaltsBeforeChangingTheSchemaOrRows() throws Exception {
        legacySchema();
        execute("INSERT INTO categories (id,name) VALUES ('00000000-0000-0000-0000-000000000030','Unmapped category')");
        assertThrows(LiquibaseException.class, () -> liquibase.update(new Contexts()));
        assertEquals("1", scalar("SELECT COUNT(*) FROM categories"));
        assertEquals("Unmapped category", scalar("SELECT name FROM categories"));
        assertThrows(SQLException.class, () -> scalar("SELECT code FROM categories"));
    }

    @Test
    void nonemptyDescriptionRequiresReviewBeforeDroppingIt() throws Exception {
        legacySchema();
        execute("INSERT INTO categories (id,name,description) VALUES ('" + WOMEN
                + "','Femme','Keep this custom description')");
        assertThrows(LiquibaseException.class, () -> liquibase.update(new Contexts()));
        assertEquals("Keep this custom description", scalar("SELECT description FROM categories"));
        assertEquals("1", scalar("SELECT COUNT(*) FROM categories"));
    }
}
