package com.convoke.integration;

import com.convoke.security.JwtService;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
class AvailabilityApiLocalPostgresTest {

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
    void storesThreeKindsAndEveryoneInTheGroupSeesThem() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        LocalDate day = LocalDate.now().plusDays(5);
        LocalDate blockDay = day.plusDays(1);

        mockMvc.perform(post("/api/groups/{name}/members/{memberId}/availability",
                        group.groupName(), alice.id())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"DAY\",\"date\":\"" + day + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("DAY"))
                .andExpect(jsonPath("$.status").value("FREE"))
                .andExpect(jsonPath("$.displayName").value(alice.name()));

        mockMvc.perform(post("/api/groups/{name}/members/{memberId}/availability",
                        group.groupName(), alice.id())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"BLOCK\",\"status\":\"BUSY\",\"date\":\"" + blockDay
                                + "\",\"startTime\":\"09:00\",\"endTime\":\"12:00\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("BLOCK"))
                .andExpect(jsonPath("$.status").value("BUSY"));

        mockMvc.perform(post("/api/groups/{name}/members/{memberId}/availability",
                        group.groupName(), alice.id())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"WEEKLY\",\"dayOfWeek\":3,\"startTime\":\"18:00\",\"endTime\":\"20:00\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("WEEKLY"))
                .andExpect(jsonPath("$.dayOfWeek").value(3));

        MvcResult listResult = mockMvc.perform(get("/api/groups/{name}/availability", group.groupName())
                        .param("from", day.minusDays(1).toString())
                        .param("to", blockDay.plusDays(1).toString())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[*].kind", containsInAnyOrder("DAY", "BLOCK", "WEEKLY")))
                .andExpect(jsonPath("$[*].displayName", everyItem(is(alice.name()))))
                .andReturn();

        assertThat(listResult.getResponse().getContentAsString())
                .doesNotContain(token)
                .doesNotContain("passwordHash");

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='AVAILABILITY_ADDED')]", hasSize(3)))
                .andExpect(jsonPath("$[0].actorName").value(bob.name()));
    }

    @Test
    void storesActorTimeZoneForTimedEntriesAndNullForWholeDayEntries() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        LocalDate day = LocalDate.now().plusDays(10);

        setMemberTimeZone(alice.id(), "America/New_York");
        setMemberTimeZone(bob.id(), "Asia/Tokyo");

        int dayEntryId = createEntry(group, alice, alice, token,
                "{\"kind\":\"DAY\",\"date\":\"" + day + "\"}");
        int blockEntryId = createEntry(group, alice, alice, token,
                "{\"kind\":\"BLOCK\",\"date\":\"" + day
                        + "\",\"startTime\":\"09:00\",\"endTime\":\"10:00\"}");
        int weeklyDayEntryId = createEntry(group, alice, alice, token,
                "{\"kind\":\"WEEKLY\",\"dayOfWeek\":3}");
        int weeklyTimedEntryId = createEntry(group, alice, alice, token,
                "{\"kind\":\"WEEKLY\",\"dayOfWeek\":3,\"startTime\":\"18:00\",\"endTime\":\"20:00\"}");

        assertThat(entryTimeZone(dayEntryId)).isNull();
        assertThat(entryTimeZone(blockEntryId)).isEqualTo("America/New_York");
        assertThat(entryTimeZone(weeklyDayEntryId)).isNull();
        assertThat(entryTimeZone(weeklyTimedEntryId)).isEqualTo("America/New_York");

        mockMvc.perform(put("/api/groups/{name}/members/{memberId}/availability/{entryId}",
                        group.groupName(), alice.id(), blockEntryId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"BLOCK\",\"date\":\"" + day
                                + "\",\"startTime\":\"11:00\",\"endTime\":\"12:00\"}"))
                .andExpect(status().isOk());

        assertThat(entryTimeZone(blockEntryId)).isEqualTo("Asia/Tokyo");
    }

    private int createEntry(GroupFixture group,
                            Member target,
                            Member actor,
                            String token,
                            String body) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/groups/{name}/members/{memberId}/availability",
                        group.groupName(), target.id())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(actor.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private void setMemberTimeZone(int memberId, String timeZone) {
        namedParameterJdbcTemplate.update(
                "UPDATE members SET time_zone = :timeZone WHERE id = :memberId",
                new MapSqlParameterSource()
                        .addValue("timeZone", timeZone)
                        .addValue("memberId", memberId));
    }

    private String entryTimeZone(int entryId) {
        return namedParameterJdbcTemplate.queryForObject(
                "SELECT time_zone FROM member_availability WHERE id = :entryId",
                new MapSqlParameterSource("entryId", entryId),
                String.class);
    }

    @Test
    void tokenFromAnotherGroupCannotReadOrWriteAvailability() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        LocalDate day = LocalDate.now().plusDays(3);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());
        Member alice = groupA.members().get(0);
        Member bob = groupB.members().get(0);

        mockMvc.perform(get("/api/groups/{name}/availability", groupB.groupName())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        mockMvc.perform(post("/api/groups/{name}/members/{memberId}/availability",
                        groupB.groupName(), bob.id())
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"DAY\",\"date\":\"" + day + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        assertThat(availabilityCount(groupB.groupId())).isZero();
    }

    @Test
    void deleteWithEntryFromAnotherMemberReturnsNotFound() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        LocalDate day = LocalDate.now().plusDays(4);

        MvcResult created = mockMvc.perform(post("/api/groups/{name}/members/{memberId}/availability",
                        group.groupName(), alice.id())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"DAY\",\"date\":\"" + day + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        int entryId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(delete("/api/groups/{name}/members/{memberId}/availability/{entryId}",
                        group.groupName(), bob.id(), entryId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(bob.id())))
                .andExpect(status().isNotFound());

        assertThat(availabilityCount(group.groupId())).isEqualTo(1);
    }

    private int availabilityCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM member_availability WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private GroupFixture createGroup(String... memberNames) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String groupName = "CON24API-" + suffix;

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
