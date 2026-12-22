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
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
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
class LoginThrottleLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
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
        groupA = createGroup("CON22-A-" + suffix, "GroupA12345", "AdminA12345", "Alice-" + suffix);
        groupB = createGroup("CON22-B-" + suffix, "GroupB12345", "AdminB12345", "Bob-" + suffix);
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
    void repeatedFailedLoginsAreThrottledWithARetryAfterHeader() throws Exception {
        lockGroup(groupA);

        MvcResult result = login(groupA.name(), "wrong-password")
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."))
                .andReturn();

        String retryAfter = result.getResponse().getHeader("Retry-After");
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 30L);
    }

    @Test
    void aLockedGroupRejectsTheCorrectPassword() throws Exception {
        lockGroup(groupA);

        login(groupA.name(), groupA.password())
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."));
    }

    @Test
    void aSuccessfulLoginForAnotherGroupIsNotSlowed() throws Exception {
        lockGroup(groupA);

        login(groupB.name(), groupB.password()).andExpect(status().isOk());

        long startedAt = System.nanoTime();
        login(groupB.name(), groupB.password())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertThat(elapsedMillis).isLessThan(5_000L);
    }

    private void lockGroup(GroupFixture group) throws Exception {
        for (int attempt = 1; attempt <= 5; attempt++) {
            login(group.name(), "wrong-password").andExpect(status().isUnauthorized());
        }
    }

    private ResultActions login(String groupName, String password) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("groupName", groupName);
        request.put("password", password);

        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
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
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        int groupId = body.get("id").asInt();
        createdGroupIds.add(groupId);

        return new GroupFixture(groupId, name, password, adminPassphrase);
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

    private record GroupFixture(int id, String name, String password, String adminPassphrase) {
    }
}
