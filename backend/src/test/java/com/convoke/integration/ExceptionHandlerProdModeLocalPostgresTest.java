package com.convoke.integration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.convoke.controllers.ExceptionHandlerTestController;
import com.convoke.utilities.MyExceptionHandler;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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

    private ListAppender<ILoggingEvent> logAppender;
    private final List<String> requestUrls = new ArrayList<>();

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
    void detachLogAppenderAndDeleteExceptionRows() {
        exceptionHandlerLogger().detachAppender(logAppender);
        logAppender.stop();
        if (!requestUrls.isEmpty()) {
            namedParameterJdbcTemplate.update(
                    "DELETE FROM exceptions WHERE url IN (:urls)",
                    new MapSqlParameterSource("urls", requestUrls));
            requestUrls.clear();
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
}
