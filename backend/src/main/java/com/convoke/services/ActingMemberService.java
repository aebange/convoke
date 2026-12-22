package com.convoke.services;

import com.convoke.models.members.ActingMember;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resolves the acting member for a request and confirms the member belongs to the
 * authenticated group. This is the single membership lookup used by request resolution
 * and history recording.
 */
@Service
public class ActingMemberService {

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    public ActingMemberService(NamedParameterJdbcTemplate namedParameterJdbcTemplate) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
    }

    public ActingMember resolve(int groupId, Integer memberId) {
        if (memberId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Acting member is required");
        }

        String sql = """
                SELECT id, display_name, time_zone
                FROM members
                WHERE id = :id
                  AND group_id = :groupId
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", memberId)
                .addValue("groupId", groupId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);
        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid acting member");
        }

        return new ActingMember(rs.getInt("id"), rs.getString("display_name"),
                rs.getString("time_zone"));
    }
}
