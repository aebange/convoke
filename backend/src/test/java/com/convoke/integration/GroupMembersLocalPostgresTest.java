package com.convoke.integration;

import com.convoke.security.JwtService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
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
class GroupMembersLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";
    private static final Timestamp FIXTURE_CREATED_AT = Timestamp.valueOf(LocalDateTime.of(2026, 1, 1, 0, 0));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<Integer> createdGroupIds = new ArrayList<>();

    private GroupFixture groupA;
    private GroupFixture groupB;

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

    @BeforeEach
    void createTwoGroupsWithMembers() {
        groupA = createGroupWithMembers("Alice", "Bob", "Cara");
        groupB = createGroupWithMembers("Dora", "Eli");
    }

    @AfterEach
    void deleteCreatedGroups() {
        if (createdGroupIds.isEmpty()) {
            return;
        }

        MapSqlParameterSource params = new MapSqlParameterSource("ids", createdGroupIds);
        namedParameterJdbcTemplate.update("DELETE FROM groups WHERE id IN (:ids)", params);
        createdGroupIds.clear();
    }

    @Test
    void authenticatedRosterReturnsDisplayNamesInStableOrder() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult result = mockMvc.perform(get("/api/groups/{name}", groupA.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(groupA.groupId()))
                .andExpect(jsonPath("$.name").value(groupA.groupName()))
                .andExpect(jsonPath("$.members", hasSize(3)))
                .andExpect(jsonPath("$.members[0].id").value(groupA.memberIds().get(0)))
                .andExpect(jsonPath("$.members[0].groupId").value(groupA.groupId()))
                .andExpect(jsonPath("$.members[0].displayName").value(groupA.memberNames().get(0)))
                .andExpect(jsonPath("$.members[0].avatar").value("default"))
                .andExpect(jsonPath("$.members[0].timeZone").value("UTC"))
                .andExpect(jsonPath("$.members[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.members[1].id").value(groupA.memberIds().get(1)))
                .andExpect(jsonPath("$.members[1].displayName").value(groupA.memberNames().get(1)))
                .andExpect(jsonPath("$.members[2].id").value(groupA.memberIds().get(2)))
                .andExpect(jsonPath("$.members[2].displayName").value(groupA.memberNames().get(2)))
                .andExpect(jsonPath("$.memberIds").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain(token)
                .doesNotContain("passwordHash")
                .doesNotContain("adminPassphraseHash")
                .doesNotContain("test-only-group-password-hash")
                .doesNotContain("test-only-admin-passphrase-hash");

        mockMvc.perform(get("/api/groups/{name}", groupA.groupName().toLowerCase(Locale.ROOT))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members", hasSize(3)));
    }

    @Test
    void rosterRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/groups/{name}", groupA.groupName()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rosterIsNotVisibleAcrossGroups() throws Exception {
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult result = mockMvc.perform(get("/api/groups/{name}", groupB.groupName())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain(groupB.groupName())
                .doesNotContain(groupB.memberNames().get(0))
                .doesNotContain(groupB.memberNames().get(1))
                .doesNotContain(String.valueOf(groupB.groupId()));
    }

    @Test
    void authenticatedMemberCreationPersistsAndRecordsHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult created = mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"  Dana  \",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.groupId").value(groupA.groupId()))
                .andExpect(jsonPath("$.displayName").value("Dana"))
                .andExpect(jsonPath("$.avatar").value("default"))
                .andExpect(jsonPath("$.timeZone").value("Europe/London"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn();

        String createdBody = created.getResponse().getContentAsString();
        assertThat(createdBody)
                .doesNotContain(token)
                .doesNotContain("passwordHash")
                .doesNotContain("adminPassphraseHash");
        int newMemberId = objectMapper.readTree(createdBody).get("id").asInt();

        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(((Number) entry.get("actor_member_id")).intValue()).isEqualTo(newMemberId);
        assertThat(entry.get("actor_name")).isEqualTo("Dana");
        assertThat(entry.get("action")).isEqualTo("MEMBER_ADDED");
        assertThat(entry.get("details")).isEqualTo("Added Dana");

        MvcResult roster = mockMvc.perform(get("/api/groups/{name}", groupA.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members", hasSize(4)))
                .andExpect(jsonPath("$.memberIds").doesNotExist())
                .andReturn();

        JsonNode members = objectMapper.readTree(roster.getResponse().getContentAsString()).get("members");
        assertThat(members.findValuesAsText("displayName")).contains("Dana");
        assertThat(members.findValuesAsText("timeZone")).contains("Europe/London");
        assertThat(historyCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void memberTimeZoneUpdatePersistsAndRecordsHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        int memberId = groupA.memberIds().get(0);
        String memberName = groupA.memberNames().get(0);

        mockMvc.perform(put("/api/groups/{name}/members/{memberId}/timezone",
                        groupA.groupName(), memberId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"timeZone\":\"America/New_York\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(memberId))
                .andExpect(jsonPath("$.displayName").value(memberName))
                .andExpect(jsonPath("$.timeZone").value("America/New_York"));

        assertThat(memberTimeZone(groupA.groupId(), memberId)).isEqualTo("America/New_York");
        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(((Number) entry.get("actor_member_id")).intValue()).isEqualTo(memberId);
        assertThat(entry.get("actor_name")).isEqualTo(memberName);
        assertThat(entry.get("action")).isEqualTo("MEMBER_TIMEZONE_CHANGED");
        assertThat(entry.get("details")).isEqualTo("Changed timezone to America/New_York");
    }

    @Test
    void memberTimeZoneUpdateRejectsInvalidTimeZones() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        int memberId = groupA.memberIds().get(0);

        for (String zone : new String[]{"", "Not/AZone", "+02:00", "GMT+2"}) {
            mockMvc.perform(put("/api/groups/{name}/members/{memberId}/timezone",
                            groupA.groupName(), memberId)
                            .header("Authorization", "Bearer " + token)
                            .header("X-Convoke-Member", String.valueOf(memberId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("timeZone", zone))))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().string("Invalid timezone"));
        }

        assertThat(memberTimeZone(groupA.groupId(), memberId)).isEqualTo("UTC");
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void memberTimeZoneUpdateCannotTouchAnotherGroupsMember() throws Exception {
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());
        int actorId = groupA.memberIds().get(0);
        int otherGroupMemberId = groupB.memberIds().get(0);

        mockMvc.perform(put("/api/groups/{name}/members/{memberId}/timezone",
                        groupA.groupName(), otherGroupMemberId)
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(actorId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"timeZone\":\"America/New_York\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Member not found"));

        assertThat(memberTimeZone(groupB.groupId(), otherGroupMemberId)).isEqualTo("UTC");
        assertThat(memberTimeZone(groupA.groupId(), actorId)).isEqualTo("UTC");
        assertThat(historyCount(groupA.groupId())).isZero();
        assertThat(historyCount(groupB.groupId())).isZero();
    }

    @Test
    void memberTimeZoneUpdateRequiresActingMember() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        int memberId = groupA.memberIds().get(0);

        mockMvc.perform(put("/api/groups/{name}/members/{memberId}/timezone",
                        groupA.groupName(), memberId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"timeZone\":\"America/New_York\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));

        assertThat(memberTimeZone(groupA.groupId(), memberId)).isEqualTo("UTC");
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void memberCreationRequiresValidTimeZone() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "displayName", "Dana-" + newSuffix(), "timeZone", "+02:00"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid timezone"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(3);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void databaseRejectsMemberWithoutTimeZone() {
        assertThatThrownBy(() -> namedParameterJdbcTemplate.update("""
                        INSERT INTO members (group_id, display_name, avatar)
                        VALUES (:groupId, :displayName, 'default')
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupA.groupId())
                        .addValue("displayName", "NoZone-" + newSuffix())))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(memberCount(groupA.groupId())).isEqualTo(3);
    }

    @Test
    void databaseRejectsBlankMemberTimeZone() {
        assertThatThrownBy(() -> namedParameterJdbcTemplate.update("""
                        INSERT INTO members (group_id, display_name, avatar, time_zone)
                        VALUES (:groupId, :displayName, 'default', '   ')
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupA.groupId())
                        .addValue("displayName", "BlankZone-" + newSuffix())))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(memberCount(groupA.groupId())).isEqualTo(3);
    }

    @Test
    void duplicateNamesAreRejectedWithoutWritingMemberOrHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String existingName = groupA.memberNames().get(0);

        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("displayName", existingName, "timeZone", "Europe/London"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Member names must be unique"));

        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("displayName", "  " + existingName.toUpperCase(Locale.ROOT) + "  ", "timeZone", "Europe/London"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Member names must be unique"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(3);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void sameNameIsAllowedInAnotherGroup() throws Exception {
        String tokenB = tokenFor(groupB.groupId(), groupB.groupName());
        String nameFromGroupA = groupA.memberNames().get(0);

        mockMvc.perform(post("/api/groups/{name}/members", groupB.groupName())
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("displayName", nameFromGroupA, "timeZone", "Europe/London"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.displayName").value(nameFromGroupA));

        assertThat(memberCount(groupB.groupId())).isEqualTo(3);
        assertThat(historyCount(groupB.groupId())).isEqualTo(1);
    }

    @Test
    void blankAndOversizedNameAreRejectedWithoutWrites() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"   \",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Member name is required"));

        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("displayName", "a".repeat(51), "timeZone", "Europe/London"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Member name must be 50 characters or fewer"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(3);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void enforcesFiftyMemberCapWithFiftiethAllowed() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String suffix = newSuffix();
        for (int i = 0; i < 46; i++) {
            addMemberDirect(groupA.groupId(), "Bulk" + i + "-" + suffix);
        }
        assertThat(memberCount(groupA.groupId())).isEqualTo(49);

        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("displayName", "Fiftieth-" + suffix, "timeZone", "Europe/London"))))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("displayName", "FiftyFirst-" + suffix, "timeZone", "Europe/London"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("A group may have at most 50 members"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(50);
        assertThat(historyCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void memberCreationRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Dana\",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isUnauthorized());

        assertThat(memberCount(groupA.groupId())).isEqualTo(3);
    }

    @Test
    void memberCreationIsNotVisibleAcrossGroups() throws Exception {
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult result = mockMvc.perform(post("/api/groups/{name}/members", groupB.groupName())
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Dana\",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(groupB.groupName());
        assertThat(memberCount(groupB.groupId())).isEqualTo(2);
        assertThat(historyCount(groupB.groupId())).isZero();
    }

    @Test
    void historyFailureRollsBackMemberCreation() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String suffix = newSuffix();
        String functionName = "forced_history_failure_" + suffix;
        String triggerName = "forced_history_failure_" + suffix;
        String newName = "Rollback-" + suffix;

        namedParameterJdbcTemplate.getJdbcTemplate().execute("""
                CREATE FUNCTION %s() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'forced history failure';
                END;
                $$
                """.formatted(functionName));
        namedParameterJdbcTemplate.getJdbcTemplate().execute(
                "CREATE TRIGGER " + triggerName
                        + " BEFORE INSERT ON group_history FOR EACH ROW EXECUTE FUNCTION "
                        + functionName + "()");

        try {
            MvcResult failureResult = mockMvc.perform(post("/api/groups/{name}/members", groupA.groupName())
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("displayName", newName, "timeZone", "Europe/London"))))
                    .andExpect(status().is5xxServerError())
                    .andReturn();

            assertThat(failureResult.getResponse().getContentAsString())
                    .matches("An unexpected error occurred\\. Refer to error code \\d+")
                    .doesNotContain("forced history failure")
                    .doesNotContain("group_history")
                    .doesNotContain("insert into")
                    .doesNotContain("PL/pgSQL");
        } finally {
            namedParameterJdbcTemplate.getJdbcTemplate().execute(
                    "DROP TRIGGER IF EXISTS " + triggerName + " ON group_history");
            namedParameterJdbcTemplate.getJdbcTemplate().execute(
                    "DROP FUNCTION IF EXISTS " + functionName + "()");
        }

        assertThat(memberCount(groupA.groupId())).isEqualTo(3);
        assertThat(memberCountByName(groupA.groupId(), newName)).isZero();
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void groupCreationAndRosterReadsDoNotWriteHistory() throws Exception {
        String suffix = newSuffix();
        String groupName = "CON20-CREATE-" + suffix;

        MvcResult created = mockMvc.perform(post("/api/groups/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", groupName,
                                "password", "Password123",
                                "adminPassphrase", "Admin12345",
                                "members", List.of(Map.of("displayName", "Alice", "timeZone", "Europe/London"), Map.of("displayName", "Bob", "timeZone", "Europe/London"))))))
                .andExpect(status().isCreated())
                .andReturn();

        int groupId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asInt();
        createdGroupIds.add(groupId);
        assertThat(historyCount(groupId)).isZero();

        String token = tokenFor(groupId, groupName);
        mockMvc.perform(get("/api/groups/{name}", groupName)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members", hasSize(2)));

        assertThat(historyCount(groupId)).isZero();
    }

    private int memberCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM members WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private String memberTimeZone(int groupId, int memberId) {
        return namedParameterJdbcTemplate.queryForObject("""
                        SELECT time_zone
                        FROM members
                        WHERE id = :memberId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("memberId", memberId)
                        .addValue("groupId", groupId),
                String.class);
    }

    private int memberCountByName(int groupId, String displayName) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM members
                        WHERE group_id = :groupId
                          AND display_name = :displayName
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("displayName", displayName),
                Integer.class);
        return count != null ? count : 0;
    }

    private int historyCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM group_history WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private Map<String, Object> onlyHistoryEntry(int groupId) {
        List<Map<String, Object>> entries = namedParameterJdbcTemplate.queryForList("""
                        SELECT actor_member_id, actor_name, action, details
                        FROM group_history
                        WHERE group_id = :groupId
                        ORDER BY id ASC
                        """,
                new MapSqlParameterSource("groupId", groupId));
        assertThat(entries).hasSize(1);
        return entries.get(0);
    }

    private int addMemberDirect(int groupId, String displayName) {
        Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO members (group_id, display_name, avatar, time_zone)
                        VALUES (:groupId, :displayName, 'default', 'UTC')
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("displayName", displayName),
                Integer.class);
        assertThat(memberId).isNotNull();
        return memberId;
    }

    private GroupFixture createGroupWithMembers(String... memberNames) {
        String suffix = newSuffix();
        String groupName = "CON20-" + suffix;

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

        List<Integer> memberIds = new ArrayList<>();
        List<String> uniqueNames = new ArrayList<>();
        for (String memberName : memberNames) {
            String uniqueName = memberName + "-" + suffix;
            Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                            INSERT INTO members (group_id, display_name, avatar, time_zone, created_at)
                            VALUES (:groupId, :displayName, 'default', 'UTC', :createdAt)
                            RETURNING id
                            """,
                    new MapSqlParameterSource()
                            .addValue("groupId", groupId)
                            .addValue("displayName", uniqueName)
                            .addValue("createdAt", FIXTURE_CREATED_AT),
                    Integer.class);
            assertThat(memberId).isNotNull();
            memberIds.add(memberId);
            uniqueNames.add(uniqueName);
        }

        return new GroupFixture(groupId, groupName, List.copyOf(memberIds), List.copyOf(uniqueNames));
    }

    private String newSuffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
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

    private record GroupFixture(int groupId,
                                String groupName,
                                List<Integer> memberIds,
                                List<String> memberNames) {
    }
}
