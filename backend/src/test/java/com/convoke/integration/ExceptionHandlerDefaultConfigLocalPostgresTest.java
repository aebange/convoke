package com.convoke.integration;

import com.convoke.controllers.ExceptionHandlerTestController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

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
class ExceptionHandlerDefaultConfigLocalPostgresTest {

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
    private Environment environment;

    private String requestUrl;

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
    void deleteExceptionRow() {
        if (requestUrl != null) {
            namedParameterJdbcTemplate.update(
                    "DELETE FROM exceptions WHERE url = :url",
                    new MapSqlParameterSource("url", requestUrl));
            requestUrl = null;
        }
    }

    @Test
    void defaultConfigurationIsProdModeAndReturnsGenericMessage() throws Exception {
        assertThat(environment.getProperty("exception_handler.return_dev_info", Boolean.class)).isFalse();

        requestUrl = "/test/exception-handler/runtime/" + java.util.UUID.randomUUID();
        MvcResult result = mockMvc.perform(get(requestUrl))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .matches(GENERIC_MESSAGE_PATTERN)
                .doesNotContain(ExceptionHandlerTestController.RAW_MESSAGE_SENTINEL);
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
