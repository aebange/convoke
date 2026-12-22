package com.convoke.integration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.convoke.controllers.ExceptionHandlerTestController;
import com.convoke.utilities.MyExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class ExceptionHandlerProdModeLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";
    private static final Pattern GENERIC_MESSAGE_PATTERN =
            Pattern.compile("^An unexpected error occurred\\. Refer to error code (\\d+)$");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private ListAppender<ILoggingEvent> logAppender;
    private final List<String> requestUrls = new ArrayList<>();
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
        registry.add("exception_handler.return_dev_info", () -> "false");
    }

    @BeforeEach
    void attachLogAppender() {
        logAppender = new ListAppender<>();
        logAppender.start();
        exceptionHandlerLogger().addAppender(logAppender);
    }

    @AfterEach
    void detachLogAppenderAndDeleteTestRows() {
        exceptionHandlerLogger().detachAppender(logAppender);
        logAppender.stop();
        if (!requestUrls.isEmpty()) {
            namedParameterJdbcTemplate.update(
                    "DELETE FROM exceptions WHERE url IN (:urls)",
                    new MapSqlParameterSource("urls", requestUrls));
            requestUrls.clear();
        }
        if (!createdGroupIds.isEmpty()) {
            namedParameterJdbcTemplate.update(
                    "DELETE FROM groups WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", createdGroupIds));
            createdGroupIds.clear();
        }
    }

    @Test
    void unexpectedExceptionReturnsGenericMessageWithStoredIdAndDoesNotLeakRawMessage() throws Exception {
        String url = "/test/exception-handler/runtime/" + UUID.randomUUID();
        requestUrls.add(url);

        MvcResult result = mockMvc.perform(get(url))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .matches(GENERIC_MESSAGE_PATTERN)
                .doesNotContain(ExceptionHandlerTestController.RAW_MESSAGE_SENTINEL);
        int exceptionId = extractExceptionId(body);

        Map<String, Object> row = namedParameterJdbcTemplate.queryForMap(
                "SELECT id, message FROM exceptions WHERE url = :url",
                new MapSqlParameterSource("url", url));
        assertThat(((Number) row.get("id")).intValue()).isEqualTo(exceptionId);
        assertThat((String) row.get("message")).contains(ExceptionHandlerTestController.RAW_MESSAGE_SENTINEL);

        assertThat(logAppender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).contains("Exception raised from call to " + url);
            assertThat(event.getThrowableProxy()).isNotNull();
            assertThat(event.getThrowableProxy().getMessage())
                    .contains(ExceptionHandlerTestController.RAW_MESSAGE_SENTINEL);
            assertThat(event.getThrowableProxy().getStackTraceElementProxyArray()).isNotEmpty();
        });
    }

    @Test
    void persistenceFailureStillReturnsGenericServerErrorWithoutId() throws Exception {
        String url = "/test/exception-handler/save-failure/" + "x".repeat(250);
        requestUrls.add(url);

        MvcResult result = mockMvc.perform(get(url))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .isEqualTo("An unexpected error occurred.")
                .doesNotContain("Refer to error code")
                .doesNotContain(ExceptionHandlerTestController.RAW_MESSAGE_SENTINEL);

        assertThat(logAppender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).contains("Failed to save exception for call to " + url);
            assertThat(event.getThrowableProxy()).isNotNull();
        });
    }

    @Test
    void unexpectedExceptionWithSecretShapedStringsDoesNotLeakThemInProdMode() throws Exception {
        String url = "/test/exception-handler/secret/" + UUID.randomUUID();
        requestUrls.add(url);

        MvcResult result = mockMvc.perform(get(url))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).matches(GENERIC_MESSAGE_PATTERN);
        assertResponseDoesNotContainSecrets(result, allSecretSentinels());
        int exceptionId = extractExceptionId(body);

        Map<String, Object> row = namedParameterJdbcTemplate.queryForMap(
                "SELECT id, message FROM exceptions WHERE url = :url",
                new MapSqlParameterSource("url", url));
        assertThat(((Number) row.get("id")).intValue()).isEqualTo(exceptionId);
        assertThat((String) row.get("message")).contains(allSecretSentinels());
    }

    @Test
    void wrongGroupPasswordLoginStillReturns401WithoutEchoingSecrets() throws Exception {
        GroupFixture group = createGroupFixture();
        String submittedPassword = "SENTINEL-submitted-password-9f3a";

        MvcResult result = login(group.name(), submittedPassword)
                .andExpect(status().isUnauthorized())
                .andExpect(content().string("Invalid group name or password"))
                .andReturn();

        assertResponseDoesNotContainSecrets(result,
                submittedPassword,
                group.password(),
                group.adminPassphrase(),
                group.passwordHash(),
                group.adminPassphraseHash());
    }

    @Test
    void invalidBodyStillReturns400InProdMode() throws Exception {
        String submittedPassword = "SENTINEL-submitted-password-invalid-body";

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupName\":\"anygroup\",\"password\":\"" + submittedPassword + "\""))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Request body is missing or malformed"))
                .andReturn();

        assertResponseDoesNotContainSecrets(result, submittedPassword);
    }

    @Test
    void typeMismatchStillReturns400InProdMode() throws Exception {
        GroupFixture group = createGroupFixture();
        String token = loginAndGetToken(group);

        MvcResult result = mockMvc.perform(get("/api/groups/{name}/events/not-a-number", group.name())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid request parameter"))
                .andReturn();

        assertGroupSecretsAreNotEchoed(result, group, token);
    }

    @Test
    void missingGroupStillReturns404InProdMode() throws Exception {
        GroupFixture group = createGroupFixture();
        String token = loginAndGetToken(group);

        MvcResult result = mockMvc.perform(get("/api/groups/{name}", "Missing-" + group.name())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andReturn();

        assertGroupSecretsAreNotEchoed(result, group, token);
    }

    @Test
    void wrongAdminPassphraseStillReturns403WithoutEchoingSecrets() throws Exception {
        GroupFixture group = createGroupFixture();
        String token = loginAndGetToken(group);
        String submittedWrongPassphrase = "SENTINEL-submitted-admin-passphrase-2c8e";

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("adminPassphrase", submittedWrongPassphrase);
        request.put("actorMemberId", group.memberId());

        MvcResult result = mockMvc.perform(post("/api/groups/{name}/admin/verify", group.name())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"))
                .andReturn();

        assertResponseDoesNotContainSecrets(result,
                submittedWrongPassphrase,
                token,
                group.password(),
                group.adminPassphrase(),
                group.passwordHash(),
                group.adminPassphraseHash());
    }

    @Test
    void loginThrottlingStillReturns429WithRetryAfterInProdMode() throws Exception {
        GroupFixture group = createGroupFixture();
        String submittedWrongPassword = "SENTINEL-submitted-password-throttle";

        for (int attempt = 1; attempt <= 5; attempt++) {
            MvcResult failed = login(group.name(), submittedWrongPassword)
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().string("Invalid group name or password"))
                    .andReturn();
            assertResponseDoesNotContainSecrets(failed,
                    submittedWrongPassword,
                    group.password(),
                    group.adminPassphrase(),
                    group.passwordHash(),
                    group.adminPassphraseHash());
        }

        MvcResult throttled = login(group.name(), submittedWrongPassword)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."))
                .andExpect(header().exists("Retry-After"))
                .andReturn();

        String retryAfter = throttled.getResponse().getHeader("Retry-After");
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 30L);
        assertResponseDoesNotContainSecrets(throttled,
                submittedWrongPassword,
                group.password(),
                group.adminPassphrase(),
                group.passwordHash(),
                group.adminPassphraseHash());
    }

    @Test
    void successfulLoginDoesNotEchoSubmittedSecretsInBodyOrHeaders() throws Exception {
        GroupFixture group = createGroupFixture();

        MvcResult result = login(group.name(), group.password())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.groupId").value(group.id()))
                .andExpect(jsonPath("$.groupName").value(group.name()))
                .andReturn();

        assertResponseDoesNotContainSecrets(result,
                group.password(),
                group.adminPassphrase(),
                group.passwordHash(),
                group.adminPassphraseHash());
    }

    private GroupFixture createGroupFixture() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String name = "CON45-" + suffix;
        String password = "GroupPass123-" + suffix;
        String adminPassphrase = "AdminPass456-" + suffix;

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", name);
        request.put("password", password);
        request.put("adminPassphrase", adminPassphrase);
        request.put("members", List.of(Map.of("displayName", "Alice-" + suffix, "timeZone", "Europe/London"), Map.of("displayName", "Bob-" + suffix, "timeZone", "Europe/London")));

        MvcResult created = mockMvc.perform(post("/api/groups/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();

        int groupId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asInt();
        createdGroupIds.add(groupId);

        Integer memberId = namedParameterJdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE group_id = :groupId ORDER BY id ASC LIMIT 1",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        Map<String, Object> hashes = namedParameterJdbcTemplate.queryForMap(
                "SELECT password_hash, admin_passphrase_hash FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId));

        return new GroupFixture(
                groupId,
                name,
                password,
                adminPassphrase,
                memberId != null ? memberId : -1,
                (String) hashes.get("password_hash"),
                (String) hashes.get("admin_passphrase_hash"));
    }

    private String loginAndGetToken(GroupFixture group) throws Exception {
        MvcResult result = login(group.name(), group.password())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions login(String groupName, String password) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("groupName", groupName);
        request.put("password", password);
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    private static void assertGroupSecretsAreNotEchoed(MvcResult result, GroupFixture group, String token) throws Exception {
        assertResponseDoesNotContainSecrets(result,
                token,
                group.password(),
                group.adminPassphrase(),
                group.passwordHash(),
                group.adminPassphraseHash());
    }

    private static void assertResponseDoesNotContainSecrets(MvcResult result, String... secrets) throws Exception {
        assertThat(result.getResponse().getContentAsString()).doesNotContain(secrets);
        for (String headerName : result.getResponse().getHeaderNames()) {
            for (String headerValue : result.getResponse().getHeaders(headerName)) {
                assertThat(headerValue)
                        .as("Response header %s", headerName)
                        .doesNotContain(secrets);
            }
        }
    }

    private static String[] allSecretSentinels() {
        return new String[]{
                ExceptionHandlerTestController.SECRET_TOKEN_SENTINEL,
                ExceptionHandlerTestController.SECRET_PASSWORD_SENTINEL,
                ExceptionHandlerTestController.SECRET_PASSWORD_HASH_SENTINEL,
                ExceptionHandlerTestController.SECRET_ADMIN_PASSPHRASE_SENTINEL,
                ExceptionHandlerTestController.SECRET_HASH_SENTINEL
        };
    }

    private static Logger exceptionHandlerLogger() {
        return (Logger) LoggerFactory.getLogger(MyExceptionHandler.class);
    }

    private static int extractExceptionId(String body) {
        Matcher matcher = GENERIC_MESSAGE_PATTERN.matcher(body);
        assertThat(matcher.matches()).isTrue();
        return Integer.parseInt(matcher.group(1));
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

    private record GroupFixture(int id,
                                String name,
                                String password,
                                String adminPassphrase,
                                int memberId,
                                String passwordHash,
                                String adminPassphraseHash) {
    }
}
