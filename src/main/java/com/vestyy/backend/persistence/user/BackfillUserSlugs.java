package com.vestyy.backend.persistence.user;

import com.vestyy.backend.service.user.UserSlugs;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.Set;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/** Portable backfill using exactly the same name normalization as registration. */
public class BackfillUserSlugs implements CustomTaskChange {
    @Override
    public void execute(Database database) throws CustomChangeException {
        Connection connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
        Set<String> used = new HashSet<>();
        try (PreparedStatement select = connection.prepareStatement(
                        "select id, first_name, last_name from users order by created_at," + " id");
                ResultSet rows = select.executeQuery();
                PreparedStatement update = connection.prepareStatement("update users set slug = ? where id = ?")) {
            while (rows.next()) {
                String base = UserSlugs.base(rows.getString("first_name"), rows.getString("last_name"));
                String candidate = base;
                for (int suffix = 2; !used.add(candidate); suffix++) {
                    candidate = base + "-" + suffix;
                }
                update.setString(1, candidate);
                update.setObject(2, rows.getObject("id"));
                update.executeUpdate();
            }
        } catch (Exception failure) {
            throw new CustomChangeException("Could not backfill user slugs", failure);
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Assigned unique profile slugs to existing users";
    }

    @Override
    public void setUp() {}

    @Override
    public void setFileOpener(ResourceAccessor accessor) {}

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
