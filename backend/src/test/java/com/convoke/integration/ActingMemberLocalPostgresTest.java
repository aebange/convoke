package com.convoke.integration;

import com.convoke.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
class ActingMemberLocalPostgresTest {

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

        MapSqlParameterSource params = new MapSqlParameterSource("ids", createdGroupIds);
        namedParameterJdbcTemplate.update("DELETE FROM groups WHERE id IN (:ids)", params);
        createdGroupIds.clear();
    }

    @Test
    void resolvesAMemberOfTheAuthenticatedGroup() throws Exception {
        GroupFixture group = createGroupWithMember("Alice");

        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                        .header("X-Convoke-Member", String.valueOf(group.memberId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberId").value(group.memberId()))
                .andExpect(jsonPath("$.displayName").value(group.memberName()));
    }

    @Test
    void rejectsAMemberFromAnotherGroup() throws Exception {
        GroupFixture groupA = createGroupWithMember("Alice");
        GroupFixture groupB = createGroupWithMember("Bob");

        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + tokenFor(groupA.groupId(), groupA.groupName()))
                        .header("X-Convoke-Member", String.valueOf(groupB.memberId())))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid acting member"));
    }

    @Test
    void rejectsANonExistentMemberWithTheSameBodyAsACrossGroupMember() throws Exception {
        GroupFixture groupA = createGroupWithMember("Alice");
        GroupFixture groupB = createGroupWithMember("Bob");
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult crossGroup = mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(groupB.memberId())))
                .andExpect(status().isBadRequest())
                .andReturn();

        MvcResult nonExistent = mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "2147483000"))
                .andExpect(status().isBadRequest())
                .andReturn();

        assertThat(crossGroup.getResponse().getContentAsString())
                .isEqualTo("Invalid acting member")
                .isEqualTo(nonExistent.getResponse().getContentAsString());
    }

    @Test
    void oneAnnotationWorksForDifferentHttpMethodsAndEndpoints() throws Exception {
        GroupFixture group = createGroupWithMember("Alice");
        String token = tokenFor(group.groupId(), group.groupName());

        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(group.memberId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value(group.memberName()));

        mockMvc.perform(delete("/api/test/acting-member")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(group.memberId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value(group.memberName()));
    }

    @Test
    void recordsHistoryAttributedToTheMemberFromTheHeader() throws Exception {
        GroupFixture group = createGroupWithMember("Alice");
        String token = tokenFor(group.groupId(), group.groupName());

        mockMvc.perform(post("/api/test/acting-member/history")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(group.memberId())))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].actorName").value(group.memberName()))
                .andExpect(jsonPath("$[0].action").value("MEMBER_ADDED"))
                .andExpect(jsonPath("$[0].details").value("Acted as " + group.memberName()));
    }

    private GroupFixture createGroupWithMember(String memberName) {
        String suffix = newSuffix();
        String groupName = "CON41-" + suffix;
        String uniqueMemberName = memberName + "-" + suffix;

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

        Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO members (group_id, display_name, avatar, time_zone)
                        VALUES (:groupId, :displayName, 'default', 'UTC')
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("displayName", uniqueMemberName),
                Integer.class);
        assertThat(memberId).isNotNull();

        return new GroupFixture(groupId, groupName, memberId, uniqueMemberName);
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

    private record GroupFixture(int groupId, String groupName, int memberId, String memberName) {
    }
}
