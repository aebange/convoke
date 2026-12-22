package com.convoke.services;

import com.convoke.models.members.ActingMember;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ActingMemberServiceTest {

    @Mock
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @InjectMocks
    private ActingMemberService actingMemberService;

    @Test
    void nullIdIsRejectedAsRequired() {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> actingMemberService.resolve(9, null));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Acting member is required", exception.getReason());
        verifyNoInteractions(namedParameterJdbcTemplate);
    }

    @Test
    void returnsTheMemberForTheAuthenticatedGroup() {
        SqlRowSet row = memberRow(101, "Alice");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM members"), any(SqlParameterSource.class)))
                .thenReturn(row);

        ActingMember actor = actingMemberService.resolve(9, 101);

        assertEquals(101, actor.memberId());
        assertEquals("Alice", actor.displayName());
        assertEquals("Europe/London", actor.timeZone());

        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(contains("FROM members"), params.capture());
        assertEquals(101, params.getValue().getValue("id"));
        assertEquals(9, params.getValue().getValue("groupId"));
    }

    @Test
    void unknownOrCrossGroupMemberIsRejected() {
        SqlRowSet missing = mock(SqlRowSet.class);
        when(missing.next()).thenReturn(false);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM members"), any(SqlParameterSource.class)))
                .thenReturn(missing);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> actingMemberService.resolve(9, 999));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Invalid acting member", exception.getReason());
        verify(namedParameterJdbcTemplate, never()).update(any(String.class), any(SqlParameterSource.class));
    }

    private SqlRowSet memberRow(int id, String displayName) {
        SqlRowSet row = mock(SqlRowSet.class);
        when(row.next()).thenReturn(true);
        when(row.getInt("id")).thenReturn(id);
        when(row.getString("display_name")).thenReturn(displayName);
        when(row.getString("time_zone")).thenReturn("Europe/London");
        return row;
    }
}
