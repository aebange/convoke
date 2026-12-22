package com.convoke.integration;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/convoke_db(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class GroupAuthorizationLocalPostgresTest {

    private static final String TEST_SCHEMA = "convoke_test";
    private static final String DATABASE_NAME = "convoke_db";
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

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
    void createTwoGroupsThroughThePublicApi() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        groupA = createGroup(
                "CON21-A-" + suffix,
                "GroupA12345",
                "AdminA12345",
                "Alice-" + suffix);
        groupB = createGroup(
                "CON21-B-" + suffix,
                "GroupB12345",
                "AdminB12345",
                "Bob-" + suffix);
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
    void groupTokenCanReadOnlyItsOwnData() throws Exception {
        String tokenA = login(groupA);
        String tokenB = login(groupB);

        MvcResult ownAGroup = mockMvc.perform(get("/api/groups/{name}", groupA.name())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(groupA.id()))
                .andExpect(jsonPath("$.name").value(groupA.name()))
                .andExpect(jsonPath("$.members", hasSize(1)))
                .andExpect(jsonPath("$.members[0].id").value(groupA.memberId()))
                .andExpect(jsonPath("$.members[0].displayName").isNotEmpty())
                .andExpect(jsonPath("$.memberIds").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn();

        assertNoSecrets(ownAGroup.getResponse().getContentAsString(), tokenA, groupA);

        mockMvc.perform(get("/api/groups/{name}", groupA.name().toLowerCase(Locale.ROOT))
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(groupA.id()));

        MvcResult crossAGroup = mockMvc.perform(get("/api/groups/{name}", groupB.name())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andReturn();

        String crossABody = crossAGroup.getResponse().getContentAsString();
        assertThat(crossABody).isEqualTo("Group not found");
        assertNoOtherGroupData(crossABody, groupB);
        assertNoSecrets(crossABody, tokenA, groupB);

        MvcResult ownBGroup = mockMvc.perform(get("/api/groups/{name}", groupB.name())
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(groupB.id()))
                .andExpect(jsonPath("$.name").value(groupB.name()))
                .andExpect(jsonPath("$.members", hasSize(1)))
                .andExpect(jsonPath("$.members[0].id").value(groupB.memberId()))
                .andExpect(jsonPath("$.members[0].displayName").isNotEmpty())
                .andExpect(jsonPath("$.memberIds").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn();

        assertNoSecrets(ownBGroup.getResponse().getContentAsString(), tokenB, groupB);

        mockMvc.perform(get("/api/groups/{name}", groupB.name().toLowerCase(Locale.ROOT))
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(groupB.id()));

        MvcResult crossBGroup = mockMvc.perform(get("/api/groups/{name}", groupA.name())
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound())
                .andReturn();

        String crossBBody = crossBGroup.getResponse().getContentAsString();
        assertThat(crossBBody).isEqualTo("Group not found");
        assertNoOtherGroupData(crossBBody, groupA);
        assertNoSecrets(crossBBody, tokenB, groupA);
    }

    @Test
    void groupListingIsNoLongerAvailable() throws Exception {
        String tokenA = login(groupA);

        MvcResult result = mockMvc.perform(get("/api/groups")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotStartWith("[");
        assertThat(result.getResponse().getContentType()).doesNotContain("application/json");
        assertNoOtherGroupData(body, groupA);
        assertNoOtherGroupData(body, groupB);
    }

    @Test
    void nameAvailabilityRemainsPublic() throws Exception {
        mockMvc.perform(get("/api/groups/check-name").param("name", groupA.name()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.available").value(false));

        String unusedName = "CON21-Unused-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        mockMvc.perform(get("/api/groups/check-name").param("name", unusedName))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(false))
                .andExpect(jsonPath("$.available").value(true));
    }

    private GroupFixture createGroup(String name,
                                     String password,
                                     String adminPassphrase,
                                     String memberName) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", name);
        request.put("password", password);
        request.put("adminPassphrase", adminPassphrase);
        request.put("members", List.of(Map.of("displayName", memberName, "timeZone", "Europe/London")));

        MvcResult result = mockMvc.perform(post("/api/groups/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.members", hasSize(1)))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.adminPassphrase").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        int groupId = body.get("id").asInt();
        int memberId = body.get("members").get(0).get("id").asInt();
        createdGroupIds.add(groupId);

        return new GroupFixture(groupId, name, password, adminPassphrase, memberId);
    }

    private String login(GroupFixture group) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("groupName", group.name());
        request.put("password", group.password());

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(group.id()))
                .andExpect(jsonPath("$.groupName").value(group.name()))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private void assertNoSecrets(String body, String token, GroupFixture group) {
        assertThat(body)
                .doesNotContain(token)
                .doesNotContain(group.password())
                .doesNotContain(group.adminPassphrase())
                .doesNotContain("passwordHash")
                .doesNotContain("adminPassphraseHash");
    }

    private void assertNoOtherGroupData(String body, GroupFixture group) {
        assertThat(body)
                .doesNotContain(group.name())
                .doesNotContain(String.valueOf(group.id()))
                .doesNotContain(String.valueOf(group.memberId()));
    }

    private record GroupFixture(int id,
                                String name,
                                String password,
                                String adminPassphrase,
                                int memberId) {
    }
}
