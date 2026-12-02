package com.convoke.controllers;

import com.convoke.models.history.GroupHistoryEntryDTO;
import com.convoke.security.GroupPrincipal;
import com.convoke.services.GroupHistoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;

@Controller
public class GroupHistoryController {

    private final GroupHistoryService groupHistoryService;

    public GroupHistoryController(GroupHistoryService groupHistoryService) {
        this.groupHistoryService = groupHistoryService;
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/history", method = RequestMethod.GET)
    public ResponseEntity<List<GroupHistoryEntryDTO>> getHistory(
            @PathVariable("name") String name,
            @AuthenticationPrincipal GroupPrincipal principal) {
        List<GroupHistoryEntryDTO> history = groupHistoryService.getHistory(name, principal.getId());
        return ResponseEntity.ok(history);
    }
}
