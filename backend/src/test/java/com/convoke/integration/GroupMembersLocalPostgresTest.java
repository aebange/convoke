package com.convoke.integration;

import com.convoke.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
        String token = jwtService.issue(groupA.groupId(), groupA.groupName());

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
        String tokenA = jwtService.issue(groupA.groupId(), groupA.groupName());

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
                            INSERT INTO members (group_id, display_name, avatar, created_at)
                            VALUES (:groupId, :displayName, 'default', :createdAt)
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
