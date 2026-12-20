package com.vestyy.backend.persistence.catalog;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import liquibase.Contexts;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class PostgresCategoryCodeMigrationIT extends CategoryCodeMigrationChecks {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:17-alpine")
            .withEnv("POSTGRES_DB", "catalog")
            .withEnv("POSTGRES_USER", "test")
            .withEnv("POSTGRES_PASSWORD", "test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    @Override
    Connection openConnection() throws SQLException {
        Connection result = DriverManager.getConnection(
                "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/catalog",
                "test",
                "test");
        // Each test uses its own schema, including extensions needed by existing migrations.
        String schema = "categories_" + java.util.UUID.randomUUID().toString().replace("-", "");
        try (var sql = result.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
            sql.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public");
            sql.execute("CREATE EXTENSION IF NOT EXISTS fuzzystrmatch WITH SCHEMA public");
            sql.execute("SET search_path TO " + schema + ", public");
        }
        return result;
    }

    @Test
    void rootSlugsMustAlsoBeUnique() throws Exception {
        liquibase.update(new Contexts());
        connection.setAutoCommit(true);
        assertThrows(
                SQLException.class,
                () -> execute(
                        "INSERT INTO categories (id,code,slug) VALUES ('00000000-0000-0000-0000-000000000025','duplicate_root','women')"));
    }
}
