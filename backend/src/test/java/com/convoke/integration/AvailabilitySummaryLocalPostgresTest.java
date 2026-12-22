package com.convoke.integration;

import com.convoke.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class AvailabilitySummaryLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    private final List<Integer> createdGroupIds = new ArrayList<>();

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("app.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("app.datasource.url", () -> System.getenv("CONVOKE_TEST_DB_URL"));
        registry.add("app.datasource.username", () -> System.getenv("CONVOKE_TEST_DB_USER"));
        registry.add("app.datasource.password", () -> System.getenv("CONVOKE_TEST_DB_PASSWORD"));
        registry.add("app.datasource.schema", () -> TEST_SCHEMA);
        registry.add("app.datasource.database-name", () -> DATABASE_NAME);
        registry.add("app.datasource.maxPoolSize", () -> "3");
        registry.add("app.datasource.flyway-migrate-on-startup", () -> "true");
        registry.add("app.datasource.flyway-clean-on-startup", () -> "false");
        registry.add("app.resolution.scheduler.enabled", () -> "false");
        registry.add("convoke.jwt.secret", () -> JWT_SECRET);
        registry.add("convoke.jwt.expiration-days", () -> "30");
    }

    @AfterEach
    void deleteCreatedGroups() {
        if (createdGroupIds.isEmpty()) {
            return;
        }
        namedParameterJdbcTemplate.update(
                "DELETE FROM groups WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", createdGroupIds));
        createdGroupIds.clear();
    }

    @Test
    void summaryResolvesDayBlockAndWeeklyLayersForTheWholeRoster() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob", "Carol");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        Member carol = group.members().get(2);
        String token = tokenFor(group.groupId(), group.groupName());

        LocalDate monday = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        LocalDate tuesday = monday.plusDays(1);
        LocalDate wednesday = monday.plusDays(2);
        LocalDate sunday = monday.plusDays(6);

        createEntry(group, alice, bob, "{\"kind\":\"WEEKLY\",\"dayOfWeek\":1}");
        createEntry(group, alice, bob, "{\"kind\":\"DAY\",\"status\":\"BUSY\",\"date\":\"" + tuesday + "\"}");
        createEntry(group, alice, bob, "{\"kind\":\"BLOCK\",\"status\":\"BUSY\",\"date\":\"" + wednesday
                + "\",\"startTime\":\"09:00\",\"endTime\":\"12:00\"}");

        createEntry(group, bob, alice, "{\"kind\":\"WEEKLY\",\"status\":\"BUSY\",\"dayOfWeek\":1}");
        createEntry(group, bob, alice, "{\"kind\":\"DAY\",\"status\":\"FREE\",\"date\":\"" + monday + "\"}");
        createEntry(group, bob, alice, "{\"kind\":\"BLOCK\",\"status\":\"BUSY\",\"date\":\"" + monday
                + "\",\"startTime\":\"09:00\",\"endTime\":\"10:00\"}");

        int historyBefore = historyCount(group.groupId());

        mockMvc.perform(get("/api/groups/{name}/availability/summary", group.groupName())
                        .param("from", monday.toString())
                        .param("to", sunday.toString())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value(monday.toString()))
                .andExpect(jsonPath("$.to").value(sunday.toString()))
                .andExpect(jsonPath("$.members", hasSize(3)))
                .andExpect(jsonPath("$.members[0].displayName").value(alice.name()))
                .andExpect(jsonPath("$.members[0].days", hasSize(7)))
                .andExpect(jsonPath("$.members[0].days[0].date").value(monday.toString()))
                .andExpect(jsonPath("$.members[0].days[0].status").value("FREE"))
                .andExpect(jsonPath("$.members[0].days[0].windows", hasSize(0)))
                .andExpect(jsonPath("$.members[0].days[1].status").value("BUSY"))
                .andExpect(jsonPath("$.members[0].days[2].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[2].windows", hasSize(1)))
                .andExpect(jsonPath("$.members[0].days[2].windows[0].startTime").value("09:00:00"))
                .andExpect(jsonPath("$.members[0].days[2].windows[0].endTime").value("12:00:00"))
                .andExpect(jsonPath("$.members[0].days[2].windows[0].status").value("BUSY"))
                .andExpect(jsonPath("$.members[0].days[3].status").value("NONE"))
                .andExpect(jsonPath("$.members[0].days[6].status").value("NONE"))
                .andExpect(jsonPath("$.members[1].displayName").value(bob.name()))
                .andExpect(jsonPath("$.members[1].days[0].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[1].days[0].windows", hasSize(1)))
                .andExpect(jsonPath("$.members[1].days[0].windows[0].startTime").value("09:00:00"))
                .andExpect(jsonPath("$.members[1].days[0].windows[0].status").value("BUSY"))
                .andExpect(jsonPath("$.members[1].days[1].status").value("NONE"))
                .andExpect(jsonPath("$.members[2].displayName").value(carol.name()))
                .andExpect(jsonPath("$.members[2].days[*].status").value(
                        org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("NONE"))))
                .andExpect(jsonPath("$.members[2].days[0].windows", hasSize(0)));

        assertThat(historyCount(group.groupId())).isEqualTo(historyBefore);
    }

    @Test
    void summaryIsGroupScopedAndRequiresAuthentication() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());
        LocalDate from = LocalDate.now().plusDays(3);
        LocalDate to = from.plusDays(1);

        mockMvc.perform(get("/api/groups/{name}/availability/summary", groupB.groupName())
                        .param("from", from.toString())
                        .param("to", to.toString())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        mockMvc.perform(get("/api/groups/{name}/availability/summary", groupA.groupName())
                        .param("from", from.toString())
                        .param("to", to.toString()))
                .andExpect(status().isUnauthorized());

        String body = mockMvc.perform(get("/api/groups/{name}/availability/summary", groupA.groupName())
                        .param("from", from.toString())
                        .param("to", to.toString())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members", hasSize(1)))
                .andExpect(jsonPath("$.members[0].displayName").value(groupA.members().get(0).name()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body).doesNotContain(groupB.members().get(0).name());
        assertThat(body).doesNotContain(tokenA);
    }


    @Test
    void summaryConvertsForEachViewerZoneAndKeepsAuthorsOwnTimes() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        LocalDate monday = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        LocalDate sunday = monday.plusDays(6);

        setMemberTimeZone(alice.id(), "America/Phoenix");
        setMemberTimeZone(bob.id(), "Asia/Tokyo");

        createEntry(group, alice, alice,
                "{\"kind\":\"BLOCK\",\"status\":\"BUSY\",\"date\":\"" + monday
                        + "\",\"startTime\":\"07:00\",\"endTime\":\"08:30\"}");
        createEntry(group, alice, alice,
                "{\"kind\":\"WEEKLY\",\"status\":\"BUSY\",\"dayOfWeek\":4,"
                        + "\"startTime\":\"16:00\",\"endTime\":\"17:00\"}");

        mockMvc.perform(get("/api/groups/{name}/availability/summary", group.groupName())
                        .param("from", monday.toString())
                        .param("to", sunday.toString())
                        .param("viewerTimeZone", "Asia/Tokyo")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0].displayName").value(alice.name()))
                .andExpect(jsonPath("$.members[0].days[0].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[0].windows", hasSize(1)))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].startTime").value("23:00:00"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].endTime").value("23:59:59"))
                .andExpect(jsonPath("$.members[0].days[1].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[1].windows", hasSize(1)))
                .andExpect(jsonPath("$.members[0].days[1].windows[0].startTime").value("00:00:00"))
                .andExpect(jsonPath("$.members[0].days[1].windows[0].endTime").value("00:30:00"))
                .andExpect(jsonPath("$.members[0].days[2].status").value("NONE"))
                .andExpect(jsonPath("$.members[0].days[3].status").value("NONE"))
                .andExpect(jsonPath("$.members[0].days[4].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[4].windows", hasSize(1)))
                .andExpect(jsonPath("$.members[0].days[4].windows[0].startTime").value("08:00:00"))
                .andExpect(jsonPath("$.members[0].days[4].windows[0].endTime").value("09:00:00"))
                .andExpect(jsonPath("$.members[0].days[5].status").value("NONE"))
                .andExpect(jsonPath("$.members[0].days[6].status").value("NONE"))
                .andExpect(jsonPath("$.members[1].days[0].status").value("NONE"));

        mockMvc.perform(get("/api/groups/{name}/availability/summary", group.groupName())
                        .param("from", monday.toString())
                        .param("to", sunday.toString())
                        .param("viewerTimeZone", "America/Phoenix")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0].days[0].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].startTime").value("07:00:00"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].endTime").value("08:30:00"))
                .andExpect(jsonPath("$.members[0].days[1].status").value("NONE"))
                .andExpect(jsonPath("$.members[0].days[3].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[3].windows[0].startTime").value("16:00:00"))
                .andExpect(jsonPath("$.members[0].days[3].windows[0].endTime").value("17:00:00"))
                .andExpect(jsonPath("$.members[0].days[4].status").value("NONE"));
    }

    @Test
    void summaryFiltersAfterConversionAtRangeEdges() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        LocalDate monday = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        LocalDate sunday = monday.plusDays(6);
        LocalDate previousSunday = monday.minusDays(1);
        LocalDate nextMonday = monday.plusDays(7);

        setMemberTimeZone(alice.id(), "America/Phoenix");
        setMemberTimeZone(bob.id(), "Asia/Tokyo");

        createEntry(group, alice, alice,
                "{\"kind\":\"BLOCK\",\"status\":\"BUSY\",\"date\":\"" + previousSunday
                        + "\",\"startTime\":\"09:00\",\"endTime\":\"10:00\"}");
        createEntry(group, bob, bob,
                "{\"kind\":\"BLOCK\",\"status\":\"BUSY\",\"date\":\"" + nextMonday
                        + "\",\"startTime\":\"01:00\",\"endTime\":\"02:00\"}");

        mockMvc.perform(get("/api/groups/{name}/availability/summary", group.groupName())
                        .param("from", monday.toString())
                        .param("to", sunday.toString())
                        .param("viewerTimeZone", "Asia/Tokyo")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0].days[0].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].startTime").value("01:00:00"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].endTime").value("02:00:00"))
                .andExpect(jsonPath("$.members[1].days[0].status").value("NONE"));

        mockMvc.perform(get("/api/groups/{name}/availability/summary", group.groupName())
                        .param("from", monday.toString())
                        .param("to", sunday.toString())
                        .param("viewerTimeZone", "America/Phoenix")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0].days[0].status").value("NONE"))
                .andExpect(jsonPath("$.members[1].days[6].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[1].days[6].windows[0].startTime").value("09:00:00"))
                .andExpect(jsonPath("$.members[1].days[6].windows[0].endTime").value("10:00:00"));
    }

    @Test
    void summaryRejectsInvalidViewerTimeZone() throws Exception {
        GroupFixture group = createGroup("Alice");
        String token = tokenFor(group.groupId(), group.groupName());
        LocalDate from = LocalDate.now().plusDays(1);

        mockMvc.perform(get("/api/groups/{name}/availability/summary", group.groupName())
                        .param("from", from.toString())
                        .param("to", from.plusDays(1).toString())
                        .param("viewerTimeZone", "Not/AZone")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    private void setMemberTimeZone(int memberId, String timeZone) {
        namedParameterJdbcTemplate.update(
                "UPDATE members SET time_zone = :timeZone WHERE id = :memberId",
                new MapSqlParameterSource()
                        .addValue("timeZone", timeZone)
                        .addValue("memberId", memberId));
    }

    private void createEntry(GroupFixture group, Member target, Member actor, String body) throws Exception {
        mockMvc.perform(post("/api/groups/{name}/members/{memberId}/availability",
                        group.groupName(), target.id())
                        .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                        .header("X-Convoke-Member", String.valueOf(actor.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    private int historyCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM group_history WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private GroupFixture createGroup(String... memberNames) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String groupName = "CON25API-" + suffix;

        Integer groupId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO groups (name, password_hash, admin_passphrase_hash)
                        VALUES (:name, :passwordHash, :adminPassphraseHash)
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("name", groupName)
                        .addValue("passwordHash", "$2a$10$test-only-group-password-hash")
                        .addValue("adminPassphraseHash", "$2a$10$test-only-admin-passphrase-hash"),
                Integer.class);
        assertThat(groupId).isNotNull();
        createdGroupIds.add(groupId);

        List<Member> members = new ArrayList<>();
        for (String name : memberNames) {
            String uniqueName = name + "-" + suffix;
            Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                            INSERT INTO members (group_id, display_name, avatar, time_zone)
                            VALUES (:groupId, :displayName, 'default', 'UTC')
                            RETURNING id
                            """,
                    new MapSqlParameterSource()
                            .addValue("groupId", groupId)
                            .addValue("displayName", uniqueName),
                    Integer.class);
            assertThat(memberId).isNotNull();
            members.add(new Member(memberId, uniqueName));
        }

        return new GroupFixture(groupId, groupName, members);
    }

    private String tokenFor(int groupId, String groupName) {
        String sessionVersion = namedParameterJdbcTemplate.queryForObject(
                "SELECT session_version::text FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                String.class);
        return jwtService.issue(groupId, groupName, sessionVersion);
    }

    private static String databaseNameFromUrl(String url) {
        if (url == null) {
            return "convoke_test";
        }
        int queryIndex = url.indexOf('?');
        String withoutQuery = queryIndex >= 0 ? url.substring(0, queryIndex) : url;
        int slashIndex = withoutQuery.lastIndexOf('/');
        return slashIndex >= 0 ? withoutQuery.substring(slashIndex + 1) : "convoke_test";
    }

    private record Member(int id, String name) {
    }

    private record GroupFixture(int groupId, String groupName, List<Member> members) {
    }
}
