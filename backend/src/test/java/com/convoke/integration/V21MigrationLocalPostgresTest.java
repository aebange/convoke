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
class V21MigrationLocalPostgresTest {

    @Test
    void backfillsTimedEntriesAndRejectsInconsistentTimeZones() throws Exception {
        String url = System.getenv("CONVOKE_TEST_DB_URL");
        String user = System.getenv("CONVOKE_TEST_DB_USER");
        String password = System.getenv("CONVOKE_TEST_DB_PASSWORD");
        String schema = "v21_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

        try {
            Flyway.configure()
                    .dataSource(url, user, password)
                    .schemas(schema)
                    .target("20")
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
                        INSERT INTO members (group_id, display_name, avatar, time_zone)
                        SELECT id, 'Alice', 'default', 'America/New_York'
                        FROM groups WHERE name = 'Legacy'
                        """);
                statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, day_of_week, start_time, end_time)
                        SELECT g.id, m.id, 'DAY', 'FREE', '2026-03-02', null, null, null
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """);
                statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, day_of_week, start_time, end_time)
                        SELECT g.id, m.id, 'BLOCK', 'BUSY', '2026-03-02', null, '09:00', '10:00'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """);
                statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, day_of_week, start_time, end_time)
                        SELECT g.id, m.id, 'WEEKLY', 'BUSY', null, 3, '18:00', '20:00'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """);
                statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, day_of_week, start_time, end_time)
                        SELECT g.id, m.id, 'WEEKLY', 'FREE', null, 4, null, null
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """);
            }

            Flyway flyway = Flyway.configure()
                    .dataSource(url, user, password)
                    .schemas(schema)
                    .load();
            flyway.migrate();

            assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("21");

            try (Connection connection = DriverManager.getConnection(url, user, password);
                 Statement statement = connection.createStatement()) {
                statement.execute("set search_path to \"" + schema + "\"");

                assertThat(columnExists(statement, "member_availability", "time_zone")).isTrue();
                assertThat(timeZoneFor(statement, "DAY", null)).isNull();
                assertThat(timeZoneFor(statement, "BLOCK", null)).isEqualTo("America/New_York");
                assertThat(timeZoneFor(statement, "WEEKLY", 3)).isEqualTo("America/New_York");
                assertThat(timeZoneFor(statement, "WEEKLY", 4)).isNull();

                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, start_time, end_time)
                        SELECT g.id, m.id, 'BLOCK', 'BUSY', '2026-03-03', '09:00', '10:00'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """)).isInstanceOf(SQLException.class);

                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, time_zone)
                        SELECT g.id, m.id, 'DAY', 'FREE', '2026-03-03', 'UTC'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """)).isInstanceOf(SQLException.class);

                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, day_of_week, start_time, end_time, time_zone)
                        SELECT g.id, m.id, 'WEEKLY', 'BUSY', 5, '18:00', '20:00', '   '
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """)).isInstanceOf(SQLException.class);

                statement.execute("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, start_time, end_time, time_zone)
                        SELECT g.id, m.id, 'BLOCK', 'BUSY', '2026-03-03', '09:00', '10:00', 'Europe/Berlin'
                        FROM groups g JOIN members m ON m.group_id = g.id
                        WHERE g.name = 'Legacy'
                        """);
            }
        } finally {
            try (Connection connection = DriverManager.getConnection(url, user, password);
                 Statement statement = connection.createStatement()) {
                statement.execute("drop schema if exists \"" + schema + "\" cascade");
            }
        }
    }

    private String timeZoneFor(Statement statement, String kind, Integer dayOfWeek) throws SQLException {
        String sql = dayOfWeek == null
                ? "SELECT time_zone FROM member_availability WHERE kind = '" + kind + "'"
                : "SELECT time_zone FROM member_availability WHERE kind = '" + kind
                    + "' AND day_of_week = " + dayOfWeek;
        try (ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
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
