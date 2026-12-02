package com.convoke.services;

import com.convoke.models.history.GroupHistoryAction;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class GroupHistoryService {

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    public GroupHistoryService(NamedParameterJdbcTemplate namedParameterJdbcTemplate) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
    }

    /**
     * Records one member-facing group activity entry in the caller's transaction.
     * Future mutation services must call this before their transaction commits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(int groupId, int actorMemberId, GroupHistoryAction action, String details) {
        String actorName = fetchActorName(groupId, actorMemberId);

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

    private String fetchActorName(int groupId, int actorMemberId) {
        String sql = """
                SELECT display_name
                FROM members
                WHERE id = :actorMemberId
                  AND group_id = :groupId
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", groupId)
                .addValue("actorMemberId", actorMemberId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);
        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid acting member");
        }
        return rs.getString("display_name");
    }
}
