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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class GroupAdminLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";
    private static final String GROUP_PASSWORD = "Group12345";
    private static final String ADMIN_PASSPHRASE = "Admin12345";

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
        registry.add("convoke.jwt.secret", () -> JWT_SECRET);
        registry.add("convoke.jwt.expiration-days", () -> "30");
    }

    @BeforeEach
    void createGroups() throws Exception {
        groupA = createGroup("CON19A");
        groupB = createGroup("CON19B");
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
    void verifyAdminAcceptsCorrectPassphraseAndSameGroupActor() throws Exception {
        String token = jwtService.issue(groupA.groupId(), groupA.groupName());

        MvcResult result = mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNoContent())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain(ADMIN_PASSPHRASE)
                .doesNotContain(GROUP_PASSWORD)
                .doesNotContain("Hash");
        assertThat(historyCount(groupA.groupId())).isZero();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void verifyAdminRejectsIncorrectAndMissingPassphrasesWithoutWrites() throws Exception {
        String token = jwtService.issue(groupA.groupId(), groupA.groupName());

        MvcResult wrong = mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody("Wrong12345", groupA.memberId())))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"))
                .andReturn();

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("actorMemberId", groupA.memberId()))))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"));

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody("   ", groupA.memberId())))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"));

        assertThat(wrong.getResponse().getContentAsString())
                .doesNotContain("Wrong12345")
                .doesNotContain(ADMIN_PASSPHRASE)
                .doesNotContain("Hash");
        assertThat(historyCount(groupA.groupId())).isZero();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void verifyAdminRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void verifyAdminRejectsAnotherGroupsPathWithGeneric404() throws Exception {
        String token = jwtService.issue(groupA.groupId(), groupA.groupName());

        MvcResult result = mockMvc.perform(post("/api/groups/{name}/admin/verify", groupB.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(groupB.groupName())
                .doesNotContain(String.valueOf(groupB.groupId()));
    }

    @Test
    void verifyAdminRejectsActorFromAnotherGroup() throws Exception {
        String token = jwtService.issue(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupB.memberId())))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid acting member"));

        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void verifyAdminRejectsMissingActor() throws Exception {
        String token = jwtService.issue(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("adminPassphrase", ADMIN_PASSPHRASE))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));
    }

    private GroupFixture createGroup(String prefix) throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String groupName = prefix + "-" + suffix;
        String memberName = "Alice-" + suffix;

        MvcResult created = mockMvc.perform(post("/api/groups/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", groupName,
                                "password", GROUP_PASSWORD,
                                "adminPassphrase", ADMIN_PASSPHRASE,
                                "memberNames", List.of(memberName)))))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode body = objectMapper.readTree(created.getResponse().getContentAsString());
        int groupId = body.get("id").asInt();
        int memberId = body.get("members").get(0).get("id").asInt();
        createdGroupIds.add(groupId);
        return new GroupFixture(groupId, groupName, memberId);
    }

    private String adminBody(String adminPassphrase, int actorMemberId) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId));
    }

    private int memberCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM members WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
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

    private static String databaseNameFromUrl(String url) {
        if (url == null) {
            return "convoke_test";
        }
        int queryIndex = url.indexOf('?');
        String withoutQuery = queryIndex >= 0 ? url.substring(0, queryIndex) : url;
        int slashIndex = withoutQuery.lastIndexOf('/');
        return slashIndex >= 0 ? withoutQuery.substring(slashIndex + 1) : "convoke_test";
    }

    private record GroupFixture(int groupId, String groupName, int memberId) {
    }
}
