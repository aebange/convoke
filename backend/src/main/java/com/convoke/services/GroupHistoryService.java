package com.convoke.services;

import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.history.GroupHistoryEntryDTO;
import com.convoke.models.members.ActingMember;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Service
public class GroupHistoryService {

    public static final String SYSTEM_ACTOR_NAME = "System";

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    private final ActingMemberService actingMemberService;

    public GroupHistoryService(NamedParameterJdbcTemplate namedParameterJdbcTemplate,
                               ActingMemberService actingMemberService) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.actingMemberService = actingMemberService;
    }

    /**
     * Records one member-facing group activity entry in the caller's transaction.
     * Future mutation services must call this before their transaction commits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(int groupId, int actorMemberId, GroupHistoryAction action, String details) {
        String actorName = fetchActorName(groupId, actorMemberId);
        insertHistory(groupId, actorMemberId, actorName, action, details);
    }

    /**
     * Records one member-facing group activity entry using an already resolved actor.
     * The membership is re-checked inside the caller's transaction because the member
     * could have been removed between resolution and recording.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(int groupId, ActingMember actor, GroupHistoryAction action, String details) {
        ActingMember resolved = actingMemberService.resolve(groupId, actor.memberId());
        insertHistory(groupId, resolved.memberId(), resolved.displayName(), action, details);
    }

    /**
     * Records one member-facing group activity entry with no acting member, for
     * automatic system actions such as cutoff resolution.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSystem(int groupId, GroupHistoryAction action, String details) {
        insertHistory(groupId, null, SYSTEM_ACTOR_NAME, action, details);
    }

    private void insertHistory(int groupId, Integer actorMemberId, String actorName,
                               GroupHistoryAction action, String details) {
        String sql = """
                INSERT INTO group_history (group_id, actor_member_id, actor_name, action, details)
                VALUES (:groupId, :actorMemberId, :actorName, :action, :details)
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", groupId)
                .addValue("actorMemberId", actorMemberId)
                .addValue("actorName", actorName)
                .addValue("action", action.name())
                .addValue("details", details);

        namedParameterJdbcTemplate.update(sql, params);
    }

    public List<GroupHistoryEntryDTO> getHistory(String groupName, int authenticatedGroupId) {
        assertGroupOwnership(groupName, authenticatedGroupId);

        String sql = """
                SELECT id, actor_name, action, details, created_at
                FROM group_history
                WHERE group_id = :groupId
                ORDER BY created_at DESC, id DESC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", authenticatedGroupId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GroupHistoryEntryDTO> entries = new ArrayList<>();
        while (rs.next()) {
            GroupHistoryEntryDTO entry = new GroupHistoryEntryDTO();
            entry.setId(rs.getInt("id"));
            entry.setActorName(rs.getString("actor_name"));
            entry.setAction(rs.getString("action"));
            entry.setDetails(rs.getString("details"));
            entry.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
            entries.add(entry);
        }
        return entries;
    }

    private void assertGroupOwnership(String groupName, int authenticatedGroupId) {
        String sql = """
                SELECT id
                FROM groups
                WHERE id = :groupId
                  AND lower(name) = lower(:name)
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", authenticatedGroupId)
                .addValue("name", groupName);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);
        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
        }
    }

    private String fetchActorName(int groupId, int actorMemberId) {
        return actingMemberService.resolve(groupId, actorMemberId).displayName();
    }
}
