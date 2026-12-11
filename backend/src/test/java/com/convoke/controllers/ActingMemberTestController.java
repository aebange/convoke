package com.convoke.controllers;

import com.convoke.models.members.ActingMember;
import com.convoke.security.ActingMemberParam;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only controller used to exercise the acting-member contract end to end. It is not
 * part of the production API.
 */
@RestController
public class ActingMemberTestController {

    @PostMapping("/api/test/acting-member")
    public ResponseEntity<ActingMember> post(@ActingMemberParam ActingMember actor) {
        return ResponseEntity.ok(actor);
    }

    @DeleteMapping("/api/test/acting-member")
    public ResponseEntity<ActingMember> delete(@ActingMemberParam ActingMember actor) {
        return ResponseEntity.ok(actor);
    }
}
