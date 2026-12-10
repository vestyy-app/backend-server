package com.vestyy.backend.persistence.user;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.UUID;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BackfillUserSlugsTest {
    @Test
    void backfillsDuplicateNamesAndSuffixCollisionsInStableOrder() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:slug-backfill-" + UUID.randomUUID())) {
            connection.createStatement().execute("create table users (id UUID primary key, first_name varchar(255), last_name varchar(255), created_at int, slug varchar(128))");
            String[][] names = {{"Jane", "Doe"}, {"Jane", "Doe"}, {"Jane", "Doe 2"}, {"Élodie", "Smith"}, {"نورة", "بن علي"}};
            try (var insert = connection.prepareStatement("insert into users (id, first_name, last_name, created_at) values (?, ?, ?, ?)")) {
                for (int index = 0; index < names.length; index++) {
                    insert.setObject(1, UUID.randomUUID());
                    insert.setString(2, names[index][0]);
                    insert.setString(3, names[index][1]);
                    insert.setInt(4, index);
                    insert.executeUpdate();
                }
            }
            Database database = mock(Database.class);
            when(database.getConnection()).thenReturn(new JdbcConnection(connection));
            new BackfillUserSlugs().execute(database);
            var slugs = new ArrayList<String>();
            try (var rows = connection.createStatement().executeQuery("select slug from users order by created_at")) {
                while (rows.next()) slugs.add(rows.getString(1));
            }
            assertThat(slugs).containsExactly("jane-doe", "jane-doe-2", "jane-doe-2-2", "elodie-smith", "نورة-بن-علي");
        }
    }
}
