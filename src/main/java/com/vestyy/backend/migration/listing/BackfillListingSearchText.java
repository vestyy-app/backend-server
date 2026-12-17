package com.vestyy.backend.migration.listing;

import com.vestyy.backend.service.listing.ListingNormalizationService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/**
 * Liquibase data backfill using the shared normalizer and a dictionary snapshot selected by the
 * migration.
 *
 * <p>Runs once the normalized columns exist. PostgreSQL refreshes any generated search vector as
 * each row is updated. UUID keyset pagination bounds memory to 500 rows per batch. JDBC writes
 * avoid entity hydration, lifecycle callbacks and application events, and preserve original text
 * and listing timestamps.
 *
 * <p>Liquibase owns the connection and transaction; this task never commits or closes that
 * connection. Rollback is declared by each changeset, using the preceding rules when appropriate.
 * The Java ICU transformation requires migration execution and cannot be exported as SQL.
 */
public class BackfillListingSearchText implements CustomTaskChange {
    private static final int BATCH_SIZE = 500;

    private String aliasesResource;

    /** Liquibase supplies the snapshot path from the versioned migration file. */
    public void setAliasesResource(String aliasesResource) {
        this.aliasesResource = aliasesResource;
    }

    /**
     * Reads original text and stores canonical search fields in bounded JDBC batches.
     *
     * @param database Liquibase database with an open JDBC connection and the normalized columns
     *     present
     * @throws CustomChangeException if the connection is not JDBC-backed or a read/write fails
     */
    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection jdbc)) {
            throw new CustomChangeException("Listing normalization requires a JDBC connection");
        }
        ListingNormalizationService normalization = aliasesResource == null
                ? new ListingNormalizationService()
                : new ListingNormalizationService(aliasesResource);
        Connection connection = jdbc.getUnderlyingConnection();
        UUID after = null;
        try {
            while (true) {
                List<Row> rows = readBatch(connection, after);
                if (rows.isEmpty()) {
                    return;
                }
                try (PreparedStatement update = connection.prepareStatement(
                        "UPDATE listings SET normalized_title = ?, normalized_description =" + " ? WHERE id = ?")) {
                    for (Row row : rows) {
                        update.setString(1, normalization.normalize(row.title()));
                        update.setString(2, normalization.normalize(row.description()));
                        update.setObject(3, row.id());
                        update.addBatch();
                    }
                    update.executeBatch();
                }
                after = rows.getLast().id();
            }
        } catch (SQLException exception) {
            throw new CustomChangeException("Could not backfill normalized listing text", exception);
        }
    }

    /**
     * Fetches the next batch using the database's UUID ordering rather than offset pagination.
     *
     * @param connection borrowed migration connection; remains open after the batch is read
     * @param after last processed ID, or null for the first batch
     * @return at most 500 original-text snapshots in ascending ID order; empty when finished
     * @throws SQLException if the batch cannot be read
     */
    private List<Row> readBatch(Connection connection, UUID after) throws SQLException {
        String where = after == null ? "" : " WHERE id > ?";
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id, title, description FROM listings" + where + " ORDER BY id LIMIT " + BATCH_SIZE)) {
            if (after != null) {
                select.setObject(1, after);
            }
            try (ResultSet result = select.executeQuery()) {
                List<Row> rows = new ArrayList<>();
                while (result.next()) {
                    rows.add(new Row(
                            result.getObject("id", UUID.class),
                            result.getString("title"),
                            result.getString("description")));
                }
                return rows;
            }
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Backfilled listing search text using ICU4J";
    }

    @Override
    public void setUp() {}

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {}

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }

    private record Row(UUID id, String title, String description) {}
}
