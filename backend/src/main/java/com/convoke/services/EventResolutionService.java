package com.convoke.services;

import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.ActingMember;
import com.convoke.services.ResolutionRules.CandidateDate;
import com.convoke.services.ResolutionRules.ConsensusRule;
import com.convoke.services.ResolutionRules.Decision;
import com.convoke.services.ResolutionRules.Method;
import com.convoke.services.ResolutionRules.Mode;
import com.convoke.services.ResolutionRules.Settings;
import com.convoke.services.ResolutionRules.TieBreak;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class EventResolutionService {

    private static final Logger logger = LoggerFactory.getLogger(EventResolutionService.class);

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    private final GroupHistoryService groupHistoryService;
    private final TransactionTemplate resolutionTransactionTemplate;

    private record LockedEvent(int id, int groupId, String status, String resolutionMode,
                               Instant votingCutoff, Integer defaultDateId, Settings settings) {
    }

    public EventResolutionService(NamedParameterJdbcTemplate namedParameterJdbcTemplate,
                                  GroupHistoryService groupHistoryService,
                                  PlatformTransactionManager transactionManager) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.groupHistoryService = groupHistoryService;
        this.resolutionTransactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Lazy cutoff check scoped to a group, used when reading an event.
     */
    @Transactional(rollbackFor = Exception.class)
    public void resolveIfDue(int groupId, int eventId) {
        resolveAtCutoffIfDue(eventId, groupId, false);
    }

    /**
     * Lazy cutoff check by event id only, for callers without a group scope.
     */
    @Transactional(rollbackFor = Exception.class)
    public void resolveIfDue(int eventId) {
        resolveAtCutoffIfDue(eventId, null, false);
    }

    /**
     * Consensus check after a vote was recorded, in the caller's transaction. The
     * voter is the history actor for the resolution.
     */
    @Transactional(rollbackFor = Exception.class)
    public void resolveEarlyEnd(int groupId, int eventId, ActingMember voter) {
        LockedEvent event = lockEvent(eventId, groupId, false);
        if (event == null || !isAutomaticProposed(event) || !event.settings().earlyEndEnabled()) {
            return;
        }

        List<CandidateDate> candidates = loadCandidates(eventId);
        Map<Integer, Integer> affirmativeCounts = loadAffirmativeCounts(eventId);
        int memberCount = loadMemberCount(event.groupId());
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates, affirmativeCounts, memberCount, Mode.AUTOMATIC, event.settings());
        if (decision.isEmpty()) {
            return;
        }

        applyResolution(event, candidates, decision.get(), voter);
    }

    /**
     * Resolves every proposed automatic event whose cutoff has passed. Each event is
     * resolved in its own transaction with FOR UPDATE SKIP LOCKED so concurrent
     * scheduler instances do not resolve the same event twice.
     */
    public void resolveExpired() {
        List<Integer> eventIds = namedParameterJdbcTemplate.queryForList("""
                        SELECT id
                        FROM events
                        WHERE status = 'PROPOSED'
                          AND resolution_mode = 'AUTOMATIC'
                          AND voting_cutoff IS NOT NULL
                          AND voting_cutoff <= now()
                        ORDER BY id
                        """,
                new MapSqlParameterSource(),
                Integer.class);

        for (Integer eventId : eventIds) {
            try {
                resolutionTransactionTemplate.executeWithoutResult(
                        status -> resolveAtCutoffIfDue(eventId, null, true));
            } catch (RuntimeException e) {
                logger.error("Failed to resolve expired voting event {}", eventId, e);
            }
        }
    }

    private void resolveAtCutoffIfDue(int eventId, Integer groupId, boolean skipLocked) {
        LockedEvent event = lockEvent(eventId, groupId, skipLocked);
        if (event == null || !isAutomaticProposed(event)) {
            return;
        }
        if (event.votingCutoff() == null || event.votingCutoff().isAfter(Instant.now())) {
            return;
        }

        List<CandidateDate> candidates = loadCandidates(eventId);
        if (candidates.isEmpty()) {
            return;
        }
        Map<Integer, Integer> affirmativeCounts = loadAffirmativeCounts(eventId);
        int totalVotes = loadTotalVotes(eventId);
        int memberCount = loadMemberCount(event.groupId());
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates, affirmativeCounts, totalVotes, event.defaultDateId(),
                memberCount, Mode.AUTOMATIC, event.settings());
        if (decision.isEmpty()) {
            return;
        }

        applyResolution(event, candidates, decision.get(), null);
    }

    private boolean isAutomaticProposed(LockedEvent event) {
        return "PROPOSED".equals(event.status()) && "AUTOMATIC".equals(event.resolutionMode());
    }

    private LockedEvent lockEvent(int eventId, Integer groupId, boolean skipLocked) {
        StringBuilder sql = new StringBuilder("""
                SELECT e.id, e.group_id, e.status, e.voting_cutoff,
                       e.resolution_mode, e.default_date_id,
                       e.consensus_rule, e.early_end_enabled, e.tie_break
                FROM events e
                WHERE e.id = :eventId
                """);
        if (groupId != null) {
            sql.append("  AND e.group_id = :groupId\n");
        }
        sql.append(" FOR UPDATE");
        if (skipLocked) {
            sql.append(" SKIP LOCKED");
        }

        MapSqlParameterSource params = new MapSqlParameterSource("eventId", eventId);
        if (groupId != null) {
            params.addValue("groupId", groupId);
        }

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql.toString(), params);
        if (!rs.next()) {
            return null;
        }
        Instant cutoff = rs.getTimestamp("voting_cutoff") != null
                ? rs.getTimestamp("voting_cutoff").toInstant() : null;
        Integer defaultDateId = rs.getInt("default_date_id");
        if (rs.wasNull()) {
            defaultDateId = null;
        }
        Settings settings = new Settings(
                ConsensusRule.valueOf(rs.getString("consensus_rule")),
                rs.getBoolean("early_end_enabled"),
                TieBreak.valueOf(rs.getString("tie_break")));
        return new LockedEvent(
                rs.getInt("id"),
                rs.getInt("group_id"),
                rs.getString("status"),
                rs.getString("resolution_mode"),
                cutoff,
                defaultDateId,
                settings);
    }

    private List<CandidateDate> loadCandidates(int eventId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT id, proposed_date
                        FROM event_dates
                        WHERE event_id = :eventId
                        ORDER BY proposed_date ASC, id ASC
                        """,
                new MapSqlParameterSource("eventId", eventId));

        List<CandidateDate> candidates = new ArrayList<>();
        while (rs.next()) {
            candidates.add(new CandidateDate(
                    rs.getInt("id"),
                    rs.getDate("proposed_date").toLocalDate()));
        }
        return candidates;
    }

    private Map<Integer, Integer> loadAffirmativeCounts(int eventId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT v.event_date_id, count(*) AS affirmative_count
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        JOIN event_vote_options o ON o.id = v.option_id
                        WHERE d.event_id = :eventId
                          AND o.position = :affirmativePosition
                        GROUP BY v.event_date_id
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("affirmativePosition", ResolutionRules.affirmativePosition()));

        Map<Integer, Integer> counts = new HashMap<>();
        while (rs.next()) {
            counts.put(rs.getInt("event_date_id"), rs.getInt("affirmative_count"));
        }
        return counts;
    }

    private int loadTotalVotes(int eventId) {
        Integer total = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        WHERE d.event_id = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return total != null ? total : 0;
    }

    private int loadMemberCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM members WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private void applyResolution(LockedEvent event, List<CandidateDate> candidates,
                                 Decision decision, ActingMember actor) {
        LocalDate confirmedDate = null;
        for (CandidateDate candidate : candidates) {
            if (candidate.id() == decision.dateId()) {
                confirmedDate = candidate.date();
                break;
            }
        }
        if (confirmedDate == null) {
            return;
        }

        int updated = namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET status = 'CONFIRMED',
                            confirmed_date_id = :confirmedDateId,
                            confirmed_at = now(),
                            resolution_method = :resolutionMethod
                        WHERE id = :eventId
                          AND group_id = :groupId
                          AND status = 'PROPOSED'
                        """,
                new MapSqlParameterSource()
                        .addValue("confirmedDateId", decision.dateId())
                        .addValue("resolutionMethod", decision.method().name())
                        .addValue("eventId", event.id())
                        .addValue("groupId", event.groupId()));
        if (updated == 0) {
            return;
        }

        String details = ResolutionRules.confirmationDetails(confirmedDate, decision.method());
        if (actor != null && decision.method() == Method.CONSENSUS) {
            groupHistoryService.record(event.groupId(), actor, GroupHistoryAction.EVENT_DATE_CONFIRMED, details);
        } else {
            groupHistoryService.recordSystem(
                    event.groupId(), GroupHistoryAction.EVENT_DATE_CONFIRMED, details);
        }
    }
}
