package com.convoke.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class V20MigrationLocalPostgresTest {

    @Test
    void migratesFromV19WithExistingDataAndPurgesIt() throws Exception {
        String url = System.getenv("CONVOKE_TEST_DB_URL");
        String user = System.getenv("CONVOKE_TEST_DB_USER");
        String password = System.getenv("CONVOKE_TEST_DB_PASSWORD");
        String schema = "v20_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

        try {
            Flyway.configure()
                    .dataSource(url, user, password)
                    .schemas(schema)
                    .target("19")
                    .load()
                    .migrate();

            try (Connection connection = DriverManager.getConnection(url, user, password);
                 Statement statement = connection.createStatement()) {
                statement.execute("set search_path to \"" + schema + "\"");
                statement.execute("""
                        INSERT INTO groups (name, password_hash, admin_passphrase_hash)
                        VALUES ('Legacy', 'hash', 'adminhash')
                        """);
                statement.execute("""
                        INSERT INTO members (group_id, display_name, avatar)
                        SELECT id, 'Alice', 'default' FROM groups WHERE name = 'Legacy'
                        """);
                statement.execute("""
                        INSERT INTO events (group_id, created_by, title, status, all_day, start_time)
                        SELECT g.id, m.id, 'Legacy timed', 'PROPOSED', false, '19:00'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """);
            }

            Flyway flyway = Flyway.configure()
                    .dataSource(url, user, password)
                    .schemas(schema)
                    .target("20")
                    .load();
            flyway.migrate();

            assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("20");

            try (Connection connection = DriverManager.getConnection(url, user, password);
                 Statement statement = connection.createStatement()) {
                statement.execute("set search_path to \"" + schema + "\"");

                assertThat(count(statement, "groups")).isZero();
                assertThat(count(statement, "members")).isZero();
                assertThat(count(statement, "events")).isZero();
                assertThat(columnExists(statement, "members", "time_zone")).isTrue();
                assertThat(columnExists(statement, "events", "time_zone")).isTrue();

                statement.execute("""
                        INSERT INTO groups (name, password_hash, admin_passphrase_hash)
                        VALUES ('AfterV20', 'hash', 'adminhash')
                        """);
                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO members (group_id, display_name, avatar)
                        SELECT id, 'Bob', 'default' FROM groups WHERE name = 'AfterV20'
                        """)).isInstanceOf(SQLException.class);
                statement.execute("""
                        INSERT INTO members (group_id, display_name, avatar, time_zone)
                        SELECT id, 'Bob', 'default', 'UTC' FROM groups WHERE name = 'AfterV20'
                        """);
                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO events (group_id, created_by, title, status, all_day, start_time)
                        SELECT g.id, m.id, 'Timed without zone', 'PROPOSED', false, '19:00'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'AfterV20'
                        """)).isInstanceOf(SQLException.class);
                statement.execute("""
                        INSERT INTO events (group_id, created_by, title, status, all_day, start_time, time_zone)
                        SELECT g.id, m.id, 'Timed with zone', 'PROPOSED', false, '19:00', 'UTC'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'AfterV20'
                        """);
            }
        } finally {
            try (Connection connection = DriverManager.getConnection(url, user, password);
                 Statement statement = connection.createStatement()) {
                statement.execute("drop schema if exists \"" + schema + "\" cascade");
            }
        }
    }

    private int count(Statement statement, String table) throws SQLException {
        try (ResultSet rs = statement.executeQuery("SELECT count(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private boolean columnExists(Statement statement, String table, String column) throws SQLException {
        try (ResultSet rs = statement.executeQuery("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND table_name = '%s'
                  AND column_name = '%s'
                """.formatted(table, column))) {
            rs.next();
            return rs.getInt(1) == 1;
        }
    }
}
