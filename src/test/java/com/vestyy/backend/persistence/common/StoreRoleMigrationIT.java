package com.vestyy.backend.persistence.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.*;
import java.util.stream.IntStream;
import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

class StoreRoleMigrationIT {
    @Test
    void convertsExistingEditorGrantsAndInvitationsAndRejectsNewEditorRoles() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:store-role-upgrade;DB_CLOSE_DELAY=-1");
                Liquibase liquibase = new Liquibase(
                        "db/changelog/db.changelog-master.yaml",
                        new ClassLoaderResourceAccessor(),
                        new JdbcConnection(connection))) {
            var changesets = liquibase.getDatabaseChangeLog().getChangeSets();
            int roleMigrationIndex = IntStream.range(0, changesets.size())
                    .filter(index -> "store-owner-manager-roles"
                            .equals(changesets.get(index).getId()))
                    .findFirst()
                    .orElseThrow();
            // Build the schema immediately before this migration, regardless of later additions.
            liquibase.update(roleMigrationIndex, "");
            try (Statement sql = connection.createStatement()) {
                sql.execute(
                        "INSERT INTO users (id,first_name,last_name,email,slug) VALUES ('00000000-0000-0000-0000-000000000001','Store','Owner','owner@example.com','owner'),('00000000-0000-0000-0000-000000000002','Store','Editor','editor@example.com','editor')");
                sql.execute(
                        "INSERT INTO stores (id,owner_id,slug,shop_name,created_at,updated_at) VALUES ('00000000-0000-0000-0000-000000000003','00000000-0000-0000-0000-000000000001','store','Store',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
                sql.execute(
                        "INSERT INTO permissions (id,user_id,resource_type,resource_id,permission_type) VALUES ('00000000-0000-0000-0000-000000000004','00000000-0000-0000-0000-000000000001','STORE','00000000-0000-0000-0000-000000000003','OWNER'),('00000000-0000-0000-0000-000000000005','00000000-0000-0000-0000-000000000002','STORE','00000000-0000-0000-0000-000000000003','EDITOR')");
                int index = 6;
                for (String status : new String[] {"PENDING", "ACCEPTED", "DECLINED"}) {
                    sql.execute(
                            "INSERT INTO store_invitations (id,store_id,inviter_id,email,role,status,created_at) VALUES ('00000000-0000-0000-0000-00000000000"
                                    + index++
                                    + "','00000000-0000-0000-0000-000000000003','00000000-0000-0000-0000-000000000001','"
                                    + status + "@example.com','EDITOR','" + status + "',CURRENT_TIMESTAMP)");
                }
            }
            liquibase.update(new Contexts());
            try (Statement sql = connection.createStatement()) {
                try (ResultSet rows =
                        sql.executeQuery("SELECT COUNT(*) FROM permissions WHERE permission_type='MANAGER'")) {
                    rows.next();
                    assertThat(rows.getInt(1)).isEqualTo(1);
                }
                try (ResultSet rows =
                        sql.executeQuery("SELECT COUNT(*) FROM permissions WHERE permission_type='OWNER'")) {
                    rows.next();
                    assertThat(rows.getInt(1)).isEqualTo(1);
                }
                try (ResultSet rows = sql.executeQuery("SELECT COUNT(*) FROM store_invitations WHERE role='MANAGER'")) {
                    rows.next();
                    assertThat(rows.getInt(1)).isEqualTo(3);
                }
                assertThrows(
                        SQLException.class,
                        () -> sql.execute(
                                "UPDATE permissions SET permission_type='EDITOR' WHERE permission_type='MANAGER'"));
                assertThrows(SQLException.class, () -> sql.execute("UPDATE store_invitations SET role='EDITOR'"));
            }
        }
    }
}
