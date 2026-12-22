package com.convoke.integration;

import com.convoke.security.JwtService;
import com.convoke.services.EventResolutionService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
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
class EventResolutionLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private EventResolutionService eventResolutionService;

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
        namedParameterJdbcTemplate.update("DELETE FROM events WHERE group_id IN (:ids)", params);
        namedParameterJdbcTemplate.update("DELETE FROM groups WHERE id IN (:ids)", params);
        createdGroupIds.clear();
    }

    @Test
    void cutoffResolutionConfirmsMostVotedDateAndRecordsSystemHistory() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob", "Carol");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        Member carol = group.members().get(2);
        String first = dateInDays(5);
        String second = dateInDays(6);
        String third = dateInDays(7);
        int eventId = createEvent(group, alice, List.of(first, second, third), null, null);
        int firstDateId = dateId(eventId, first);
        int secondDateId = dateId(eventId, second);
        int yes = optionIdAtPosition(eventId, 0);
        int no = optionIdAtPosition(eventId, 1);

        putVote(group, alice, eventId, secondDateId, yes).andExpect(status().isOk());
        putVote(group, bob, eventId, secondDateId, yes).andExpect(status().isOk());
        putVote(group, carol, eventId, secondDateId, no).andExpect(status().isOk());
        putVote(group, carol, eventId, firstDateId, yes).andExpect(status().isOk());

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()));

        setCutoffPast(eventId);
        eventResolutionService.resolveExpired();

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(secondDateId))
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value("CUTOFF"));

        Map<String, Object> history = onlyConfirmationHistory(group.groupId());
        assertThat(((Number) history.get("group_id")).intValue()).isEqualTo(group.groupId());
        assertThat(history.get("actor_member_id")).isNull();
        assertThat(history.get("actor_name")).isEqualTo("System");
        assertThat((String) history.get("details")).contains(second).contains("CUTOFF");
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isEqualTo(1);

        eventResolutionService.resolveExpired();
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isEqualTo(1);
        assertThat(dateConfirmation(group.groupId(), eventId)).isEqualTo(secondDateId);
    }

    @Test
    void lazyGetAndListResolveExpiredEvents() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int yes = 0;

        int eventForGet = createEvent(group, alice, List.of(first, second), null, null);
        int getSecondDateId = dateId(eventForGet, second);
        putVote(group, alice, eventForGet, getSecondDateId, optionIdAtPosition(eventForGet, yes))
                .andExpect(status().isOk());
        setCutoffPast(eventForGet);

        getEvent(group, eventForGet)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(getSecondDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("CUTOFF"));

        int eventForList = createEvent(group, alice, List.of(first, second), null, null);
        int listFirstDateId = dateId(eventForList, first);
        putVote(group, alice, eventForList, listFirstDateId, optionIdAtPosition(eventForList, yes))
                .andExpect(status().isOk());
        setCutoffPast(eventForList);

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + tokenFor(group)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(eventForList))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].confirmedDateId").value(listFirstDateId))
                .andExpect(jsonPath("$[0].resolutionMethod").value("CUTOFF"))
                .andExpect(jsonPath("$[1].id").value(eventForGet))
                .andExpect(jsonPath("$[1].status").value("CONFIRMED"));
    }

    @Test
    void consensusConfirmsEarlyAndUsesVoterAsHistoryActor() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), null, null);
        int firstDateId = dateId(eventId, first);
        int yes = optionIdAtPosition(eventId, 0);

        putVote(group, alice, eventId, firstDateId, yes)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()));

        putVote(group, bob, eventId, firstDateId, yes)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value("CONSENSUS"));

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("CONSENSUS"));

        Map<String, Object> history = onlyConfirmationHistory(group.groupId());
        assertThat(((Number) history.get("actor_member_id")).intValue()).isEqualTo(bob.id());
        assertThat(history.get("actor_name")).isEqualTo(bob.name());
        assertThat((String) history.get("details")).contains(first).contains("CONSENSUS");
    }

    @Test
    void cutoffTieGoesToEarliestDateNotDefaultDate() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), null, second);
        int firstDateId = dateId(eventId, first);
        int secondDateId = dateId(eventId, second);
        int yes = optionIdAtPosition(eventId, 0);

        putVote(group, alice, eventId, secondDateId, yes).andExpect(status().isOk());
        putVote(group, bob, eventId, firstDateId, yes).andExpect(status().isOk());
        setCutoffPast(eventId);
        eventResolutionService.resolveExpired();

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("CUTOFF"));
    }

    @Test
    void cutoffWithNoVotesConfirmsTheDefaultDate() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), null, second);
        int secondDateId = dateId(eventId, second);

        setCutoffPast(eventId);
        eventResolutionService.resolveExpired();

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(secondDateId))
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value("NO_VOTES"));

        Map<String, Object> history = onlyConfirmationHistory(group.groupId());
        assertThat(history.get("actor_member_id")).isNull();
        assertThat(history.get("actor_name")).isEqualTo("System");
        assertThat((String) history.get("details")).contains(second).contains("NO_VOTES");
    }

    @Test
    void manualEventPastCutoffStaysProposedAfterScheduledResolution() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), "MANUAL", null);
        int firstDateId = dateId(eventId, first);
        putVote(group, alice, eventId, firstDateId, optionIdAtPosition(eventId, 0))
                .andExpect(status().isOk());
        setCutoffPast(eventId);

        eventResolutionService.resolveExpired();

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()))
                .andExpect(jsonPath("$.confirmedAt").value(nullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value(nullValue()))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"));
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isZero();
    }

    @Test
    void manualEventDoesNotResolveEarlyAtConsensus() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), "MANUAL", null);
        int firstDateId = dateId(eventId, first);
        int yes = optionIdAtPosition(eventId, 0);

        putVote(group, alice, eventId, firstDateId, yes).andExpect(status().isOk());
        putVote(group, bob, eventId, firstDateId, yes)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()));

        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isZero();
    }

    @Test
    void votingAndAddingDatesAreRejectedAfterResolution() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        String first = dateInDays(5);
        String second = dateInDays(6);
        String third = dateInDays(7);
        int eventId = createEvent(group, alice, List.of(first, second), null, null);
        int firstDateId = dateId(eventId, first);
        int yes = optionIdAtPosition(eventId, 0);

        setCutoffPast(eventId);
        eventResolutionService.resolveExpired();

        putVote(group, alice, eventId, firstDateId, yes)
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting is not open for this event"));
        postDate(group, alice, eventId, "{\"date\":\"" + third + "\"}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting is not open for this event"));

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("NO_VOTES"))
                .andExpect(jsonPath("$.dates", hasSize(2)))
                .andExpect(jsonPath("$.dates[0].votes", hasSize(0)));
        assertThat(voteRows(eventId)).isZero();
        assertThat(dateCount(eventId)).isEqualTo(2);
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isEqualTo(1);
    }

    @Test
    void cancelledEventIsNeverAutoResolved() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), null, null);
        int firstDateId = dateId(eventId, first);

        setCutoffPast(eventId);
        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET status = 'CANCELLED',
                            cancelled_at = now()
                        WHERE id = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId));

        eventResolutionService.resolveExpired();

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()))
                .andExpect(jsonPath("$.confirmedAt").value(nullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value(nullValue()));
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isZero();

        putVote(group, alice, eventId, firstDateId, optionIdAtPosition(eventId, 0))
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is cancelled"));
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isZero();
    }

    @Test
    void allYesEventPastCutoffWithoutFullAgreementConfirmsDefaultDateAsNoConsensus() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob", "Carol");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        Member carol = group.members().get(2);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), null, second);
        int firstDateId = dateId(eventId, first);
        int secondDateId = dateId(eventId, second);
        int yes = optionIdAtPosition(eventId, 0);
        int no = optionIdAtPosition(eventId, 1);

        setResolutionSettings(eventId, "ALL_YES", true, "EARLIEST");
        putVote(group, alice, eventId, secondDateId, yes).andExpect(status().isOk());
        putVote(group, bob, eventId, secondDateId, yes).andExpect(status().isOk());
        putVote(group, carol, eventId, secondDateId, no).andExpect(status().isOk());
        putVote(group, carol, eventId, firstDateId, yes).andExpect(status().isOk());

        setCutoffPast(eventId);
        eventResolutionService.resolveExpired();

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(secondDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("NO_CONSENSUS"));

        Map<String, Object> history = onlyConfirmationHistory(group.groupId());
        assertThat(history.get("actor_member_id")).isNull();
        assertThat(history.get("actor_name")).isEqualTo("System");
        assertThat((String) history.get("details")).contains(second).contains("NO_CONSENSUS");
    }

    @Test
    void earlyEndOffEventDoesNotConfirmOnConsensus() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), null, null);
        int firstDateId = dateId(eventId, first);
        int yes = optionIdAtPosition(eventId, 0);

        setResolutionSettings(eventId, "MOST_VOTES", false, "EARLIEST");
        putVote(group, alice, eventId, firstDateId, yes)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"));
        putVote(group, bob, eventId, firstDateId, yes)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value(nullValue()));

        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isZero();
    }

    @Test
    void latestTieBreakConfirmsLatestDateAtCutoff() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        int eventId = createEvent(group, alice, List.of(first, second), null, first);
        int firstDateId = dateId(eventId, first);
        int secondDateId = dateId(eventId, second);
        int yes = optionIdAtPosition(eventId, 0);

        setResolutionSettings(eventId, "MOST_VOTES", true, "LATEST");
        putVote(group, alice, eventId, firstDateId, yes).andExpect(status().isOk());
        putVote(group, bob, eventId, secondDateId, yes).andExpect(status().isOk());
        setCutoffPast(eventId);
        eventResolutionService.resolveExpired();

        getEvent(group, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(secondDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("CUTOFF"));
    }

    @Test
    void existingEventsKeepDefaultsAfterMigration() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        Integer legacyEventId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO events (group_id, created_by, title)
                        VALUES (:groupId, :memberId, 'Legacy event')
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", group.groupId())
                        .addValue("memberId", alice.id()),
                Integer.class);
        assertThat(legacyEventId).isNotNull();

        Map<String, Object> defaults = namedParameterJdbcTemplate.queryForMap("""
                        SELECT consensus_rule, early_end_enabled, tie_break
                        FROM events
                        WHERE id = :eventId
                        """,
                new MapSqlParameterSource("eventId", legacyEventId));
        assertThat(defaults.get("consensus_rule")).isEqualTo("MOST_VOTES");
        assertThat(defaults.get("early_end_enabled")).isEqualTo(true);
        assertThat(defaults.get("tie_break")).isEqualTo("EARLIEST");
    }

    @Test
    void nullCutoffEventRejectsNonDefaultSettingsAtDatabaseLevel() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        int eventId = createSingleDateEvent(group, alice, dateInDays(5));

        assertThatThrownBy(() -> setResolutionSettings(eventId, "ALL_YES", true, "EARLIEST"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> setResolutionSettings(eventId, "MOST_VOTES", false, "EARLIEST"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> setResolutionSettings(eventId, "MOST_VOTES", true, "LATEST"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private ResultActions getEvent(GroupFixture group, int eventId) throws Exception {
        return mockMvc.perform(get("/api/groups/{name}/events/{eventId}",
                        group.groupName(), eventId)
                .header("Authorization", "Bearer " + tokenFor(group)));
    }

    private ResultActions putVote(GroupFixture group, Member actor, int eventId, int dateId,
                                  int optionId) throws Exception {
        return mockMvc.perform(put("/api/groups/{name}/events/{eventId}/dates/{dateId}/vote",
                        group.groupName(), eventId, dateId)
                .header("Authorization", "Bearer " + tokenFor(group))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"optionId\":" + optionId + "}"));
    }

    private ResultActions postDate(GroupFixture group, Member actor, int eventId,
                                   String json) throws Exception {
        return mockMvc.perform(post("/api/groups/{name}/events/{eventId}/dates",
                        group.groupName(), eventId)
                .header("Authorization", "Bearer " + tokenFor(group))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private int createEvent(GroupFixture group, Member actor, List<String> dates,
                            String resolutionMode, String defaultDate) throws Exception {
        StringBuilder json = new StringBuilder("{\"title\":\"Games night\",\"dates\":[");
        for (int i = 0; i < dates.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append('"').append(dates.get(i)).append('"');
        }
        json.append(']');
        if (defaultDate != null) {
            json.append(",\"defaultDate\":\"").append(defaultDate).append('"');
        }
        json.append(",\"votingConfig\":{\"votingCutoff\":\"")
                .append(futureCutoff()).append('"');
        if (resolutionMode != null) {
            json.append(",\"resolutionMode\":\"").append(resolutionMode).append('"');
        }
        json.append("}}");

        MvcResult created = mockMvc.perform(post("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + tokenFor(group))
                        .header("X-Convoke-Member", String.valueOf(actor.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.toString()))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    private int createSingleDateEvent(GroupFixture group, Member actor, String date) throws Exception {
        MvcResult created = mockMvc.perform(post("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + tokenFor(group))
                        .header("X-Convoke-Member", String.valueOf(actor.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"dates\":[\"" + date + "\"]}"))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    private void setCutoffPast(int eventId) {
        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET voting_cutoff = now() - interval '1 hour'
                        WHERE id = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId));
    }

    private void setResolutionSettings(int eventId, String consensusRule, boolean earlyEndEnabled,
                                       String tieBreak) {
        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET consensus_rule = :consensusRule,
                            early_end_enabled = :earlyEndEnabled,
                            tie_break = :tieBreak
                        WHERE id = :eventId
                        """,
                new MapSqlParameterSource()
                        .addValue("consensusRule", consensusRule)
                        .addValue("earlyEndEnabled", earlyEndEnabled)
                        .addValue("tieBreak", tieBreak)
                        .addValue("eventId", eventId));
    }

    private int dateId(int eventId, String date) {
        Integer id = namedParameterJdbcTemplate.queryForObject("""
                        SELECT id
                        FROM event_dates
                        WHERE event_id = :eventId
                          AND proposed_date = CAST(:date AS date)
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("date", date),
                Integer.class);
        assertThat(id).isNotNull();
        return id;
    }

    private int optionIdAtPosition(int eventId, int position) {
        Integer id = namedParameterJdbcTemplate.queryForObject("""
                        SELECT id
                        FROM event_vote_options
                        WHERE event_id = :eventId
                          AND position = :position
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("position", position),
                Integer.class);
        assertThat(id).isNotNull();
        return id;
    }

    private Map<String, Object> onlyConfirmationHistory(int groupId) {
        List<Map<String, Object>> rows = namedParameterJdbcTemplate.queryForList("""
                        SELECT group_id, actor_member_id, actor_name, action, details
                        FROM group_history
                        WHERE group_id = :groupId
                          AND action = 'EVENT_DATE_CONFIRMED'
                        ORDER BY id ASC
                        """,
                new MapSqlParameterSource("groupId", groupId));
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private int historyCount(int groupId, String action) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM group_history
                        WHERE group_id = :groupId
                          AND action = :action
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("action", action),
                Integer.class);
        return count != null ? count : 0;
    }

    private int dateConfirmation(int groupId, int eventId) {
        Integer confirmedDateId = namedParameterJdbcTemplate.queryForObject("""
                        SELECT confirmed_date_id
                        FROM events
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId),
                Integer.class);
        return confirmedDateId != null ? confirmedDateId : 0;
    }

    private int dateCount(int eventId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM event_dates WHERE event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int voteRows(int eventId) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        WHERE d.event_id = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return count != null ? count : 0;
    }

    private GroupFixture createGroup(String... memberNames) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String groupName = "CON30RES-" + suffix;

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

        List<Member> members = new ArrayList<>();
        for (String name : memberNames) {
            String uniqueName = name + "-" + suffix;
            Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                            INSERT INTO members (group_id, display_name, avatar, time_zone)
                            VALUES (:groupId, :displayName, 'default', 'UTC')
                            RETURNING id
                            """,
                    new MapSqlParameterSource()
                            .addValue("groupId", groupId)
                            .addValue("displayName", uniqueName),
                    Integer.class);
            assertThat(memberId).isNotNull();
            members.add(new Member(memberId, uniqueName));
        }

        return new GroupFixture(groupId, groupName, members);
    }

    private String tokenFor(GroupFixture group) {
        String sessionVersion = namedParameterJdbcTemplate.queryForObject(
                "SELECT session_version::text FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", group.groupId()),
                String.class);
        return jwtService.issue(group.groupId(), group.groupName(), sessionVersion);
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

    private static String dateInDays(int days) {
        return LocalDate.now().plusDays(days).toString();
    }

    private static String futureCutoff() {
        return Instant.now().plus(2, ChronoUnit.DAYS)
                .truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private record Member(int id, String name) {
    }

    private record GroupFixture(int groupId, String groupName, List<Member> members) {
    }
}
