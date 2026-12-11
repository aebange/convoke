package com.convoke.controllers;

import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.ActingMember;
import com.convoke.security.ActingMemberParam;
import com.convoke.security.GroupPrincipal;
import com.convoke.services.GroupHistoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only controller used to exercise the acting-member contract end to end. It is not
 * part of the production API.
 */
@RestController
public class ActingMemberTestController {

    private final GroupHistoryService groupHistoryService;

    public ActingMemberTestController(GroupHistoryService groupHistoryService) {
        this.groupHistoryService = groupHistoryService;
    }

    @PostMapping("/api/test/acting-member")
    public ResponseEntity<ActingMember> post(@ActingMemberParam ActingMember actor) {
        return ResponseEntity.ok(actor);
    }

    @DeleteMapping("/api/test/acting-member")
    public ResponseEntity<ActingMember> delete(@ActingMemberParam ActingMember actor) {
        return ResponseEntity.ok(actor);
    }

    @Transactional
    @PostMapping("/api/test/acting-member/history")
    public ResponseEntity<ActingMember> recordHistory(@ActingMemberParam ActingMember actor,
                                                      @AuthenticationPrincipal GroupPrincipal principal) {
        groupHistoryService.record(principal.getId(), actor, GroupHistoryAction.MEMBER_ADDED,
                "Acted as " + actor.displayName());
        return ResponseEntity.ok(actor);
    }
}
