package com.vestyy.backend.persistence.catalog;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

class CategoryCodeMigrationIT extends CategoryCodeMigrationChecks {
    @Override
    Connection openConnection() throws SQLException {
        return DriverManager.getConnection("jdbc:h2:mem:category-codes-" + UUID.randomUUID());
    }
}
