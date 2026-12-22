package com.convoke.integration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.convoke.security.JwtService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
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

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class GroupSessionInvalidationLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";
    private static final String GROUP_PASSWORD = "Group12345";
    private static final String ADMIN_PASSPHRASE = "Admin12345";
    private static final String NEW_PASSWORD = "Changed12345";
    private static final String NEW_ADMIN_PASSPHRASE = "NewAdmin12345";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<Integer> createdGroupIds = new ArrayList<>();

    private GroupFixture group;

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
    void createGroup() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String groupName = "CON39-" + suffix;
        String memberName = "Alice-" + suffix;

        MvcResult created = mockMvc.perform(post("/api/groups/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", groupName,
                                "password", GROUP_PASSWORD,
                                "adminPassphrase", ADMIN_PASSPHRASE,
                                "members", List.of(Map.of("displayName", memberName, "timeZone", "Europe/London"))))))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode body = objectMapper.readTree(created.getResponse().getContentAsString());
        int groupId = body.get("id").asInt();
        int memberId = body.get("members").get(0).get("id").asInt();
        createdGroupIds.add(groupId);
        group = new GroupFixture(groupId, groupName, memberId, memberName);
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
    void validSessionKeepsWorkingAcrossRequests() throws Exception {
        String token = login(GROUP_PASSWORD);

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/auth/session")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isNoContent());
        }
    }

    @Test
    void deletedGroupTokenIsRejected() throws Exception {
        String token = login(GROUP_PASSWORD);

        mockMvc.perform(delete("/api/groups/{name}/admin", group.name())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, group.memberId())))
                .andExpect(status().isNoContent());

        assertThat(currentSessionVersion(group.id())).isNull();

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/groups/{name}", group.name())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void recreatedGroupWithSameIdAndNameRejectsOldToken() throws Exception {
        String token = login(GROUP_PASSWORD);
        String oldVersion = currentSessionVersion(group.id());

        namedParameterJdbcTemplate.update(
                "DELETE FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", group.id()));
        namedParameterJdbcTemplate.update("""
                        INSERT INTO groups (id, name, password_hash, admin_passphrase_hash)
                        VALUES (:groupId, :name, :passwordHash, :adminPassphraseHash)
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", group.id())
                        .addValue("name", group.name())
                        .addValue("passwordHash", "$2a$10$test-only-group-password-hash")
                        .addValue("adminPassphraseHash", "$2a$10$test-only-admin-passphrase-hash"));

        assertThat(currentSessionVersion(group.id())).isNotEqualTo(oldVersion);

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/groups/{name}", group.name())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void passwordChangeInvalidatesOldTokenAndReturnsWorkingToken() throws Exception {
        String token = login(GROUP_PASSWORD);

        MvcResult changed = mockMvc.perform(put("/api/groups/{name}/admin/password", group.name())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(passwordBody(ADMIN_PASSPHRASE, group.memberId(), NEW_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        String newToken = objectMapper.readTree(changed.getResponse().getContentAsString())
                .get("token").asText();

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + newToken))
                .andExpect(status().isNoContent());

        login(GROUP_PASSWORD, status().isUnauthorized());
        login(NEW_PASSWORD, status().isOk());
    }

    @Test
    void passphraseChangeInvalidatesOldTokenAndReturnsWorkingToken() throws Exception {
        String token = login(GROUP_PASSWORD);

        MvcResult changed = mockMvc.perform(put("/api/groups/{name}/admin/passphrase", group.name())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(passphraseBody(ADMIN_PASSPHRASE, group.memberId(), NEW_ADMIN_PASSPHRASE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        String newToken = objectMapper.readTree(changed.getResponse().getContentAsString())
                .get("token").asText();

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + newToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", group.name())
                        .header("Authorization", "Bearer " + newToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(NEW_ADMIN_PASSPHRASE, group.memberId())))
                .andExpect(status().isNoContent());
    }

    @Test
    void renameInvalidatesOldTokenAndReturnsWorkingToken() throws Exception {
        String token = login(GROUP_PASSWORD);
        String newName = group.name() + "NEW";

        MvcResult renamed = mockMvc.perform(put("/api/groups/{name}/admin/name", group.name())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "adminPassphrase", ADMIN_PASSPHRASE,
                                "actorMemberId", group.memberId(),
                                "newName", newName))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupName").value(newName))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        String newToken = objectMapper.readTree(renamed.getResponse().getContentAsString())
                .get("token").asText();

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + newToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void missingSessionVersionClaimIsRejected() throws Exception {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(JWT_SECRET));
        long now = System.currentTimeMillis();

        String legacyToken = Jwts.builder()
                .subject(String.valueOf(group.id()))
                .claim("groupId", group.id())
                .claim("groupName", group.name())
                .issuedAt(new Date(now))
                .expiration(new Date(now + 60_000))
                .signWith(key)
                .compact();

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + legacyToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() throws Exception {
        String otherSecret = Base64.getEncoder()
                .encodeToString("abcdefghijklmnopqrstuvwxyz012345".getBytes(StandardCharsets.UTF_8));
        JwtService otherService = new JwtService(otherSecret, 30);

        String foreignToken = otherService.issue(
                group.id(), group.name(), currentSessionVersion(group.id()));

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + foreignToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void sessionEndpointRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/auth/session"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void staleSessionRequestLogsNoTokenOrSessionVersion() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Logger appLogger = (Logger) LoggerFactory.getLogger("com.convoke");
        Level previousRootLevel = root.getLevel();
        Level previousAppLevel = appLogger.getLevel();
        boolean previousAppAdditivity = appLogger.isAdditive();

        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        root.setLevel(Level.TRACE);
        appLogger.setLevel(Level.TRACE);
        appLogger.setAdditive(true);

        try {
            LoggerFactory.getLogger("com.convoke.test.canary").info("canary-log-capture");
            assertThat(appender.list)
                    .anyMatch(event -> "canary-log-capture".equals(event.getFormattedMessage()));

            String token = login(GROUP_PASSWORD);
            String oldVersion = currentSessionVersion(group.id());

            mockMvc.perform(delete("/api/groups/{name}/admin", group.name())
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(adminBody(ADMIN_PASSPHRASE, group.memberId())))
                    .andExpect(status().isNoContent());

            mockMvc.perform(get("/api/auth/session")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());

            assertThat(appender.list).isNotEmpty();
            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage())
                        .doesNotContain(token)
                        .doesNotContain(oldVersion)
                        .doesNotContain("session_version");
            }
        } finally {
            root.detachAppender(appender);
            root.setLevel(previousRootLevel);
            appLogger.setLevel(previousAppLevel);
            appLogger.setAdditive(previousAppAdditivity);
            appender.stop();
        }
    }

    private String login(String password) throws Exception {
        MvcResult result = login(password, status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("token").asText();
    }

    private org.springframework.test.web.servlet.ResultActions login(
            String password, org.springframework.test.web.servlet.ResultMatcher expectedStatus) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "groupName", group.name(),
                                "password", password))))
                .andExpect(expectedStatus);
    }

    private String adminBody(String adminPassphrase, int actorMemberId) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId));
    }

    private String passwordBody(String adminPassphrase, int actorMemberId, String newPassword) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId,
                "newPassword", newPassword));
    }

    private String passphraseBody(String adminPassphrase,
                                  int actorMemberId,
                                  String newAdminPassphrase) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId,
                "newAdminPassphrase", newAdminPassphrase));
    }

    private String currentSessionVersion(int groupId) {
        List<String> versions = namedParameterJdbcTemplate.queryForList(
                "SELECT session_version::text FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                String.class);
        return versions.isEmpty() ? null : versions.get(0);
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

    private record GroupFixture(int id, String name, int memberId, String memberName) {
    }
}
