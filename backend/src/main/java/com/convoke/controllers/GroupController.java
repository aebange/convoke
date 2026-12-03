package com.convoke.controllers;

import com.convoke.models.groups.AdminActionDTO;
import com.convoke.models.groups.CreateGroupDTO;
import com.convoke.models.groups.GetGroupDTO;
import com.convoke.models.groups.GetGroupDetailDTO;
import com.convoke.models.groups.GetGroupNameAvailabilityDTO;
import com.convoke.models.members.CreateMemberDTO;
import com.convoke.models.members.GetMemberDTO;
import com.convoke.security.GroupPrincipal;
import com.convoke.services.GroupService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

@Controller
public class GroupController {

    private final GroupService groupService;

    public GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    @RequestMapping(value = "/api/groups/create", method = RequestMethod.POST)
    public ResponseEntity<GetGroupDTO> createGroup(@RequestBody CreateGroupDTO createGroupDTO) throws Exception {
        GetGroupDTO created = groupService.createGroup(createGroupDTO);
        return ResponseEntity.status(201).body(created);
    }

    @RequestMapping(value = "/api/groups/check-name", method = RequestMethod.GET)
    public ResponseEntity<GetGroupNameAvailabilityDTO> checkGroupName(@RequestParam("name") String name) throws Exception {
        GetGroupNameAvailabilityDTO result = groupService.checkGroupName(name);
        return ResponseEntity.ok(result);
    }

    @RequestMapping(value = "/api/groups/{name}/admin/verify", method = RequestMethod.POST)
    public ResponseEntity<Void> verifyAdmin(@PathVariable("name") String name,
                                            @RequestBody AdminActionDTO adminActionDTO,
                                            @AuthenticationPrincipal GroupPrincipal principal) {
        groupService.verifyAdmin(name, principal.getId(), adminActionDTO);
        return ResponseEntity.noContent().build();
    }

    @RequestMapping(value = "/api/groups/{name}/members", method = RequestMethod.POST)
    public ResponseEntity<GetMemberDTO> addMember(@PathVariable("name") String name,
                                                  @RequestBody CreateMemberDTO createMemberDTO,
                                                  @AuthenticationPrincipal GroupPrincipal principal) throws Exception {
        GetMemberDTO created = groupService.addMember(name, principal.getId(), createMemberDTO);
        return ResponseEntity.status(201).body(created);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}", method = RequestMethod.GET)
    public ResponseEntity<GetGroupDetailDTO> getGroup(@PathVariable("name") String name,
                                                      @AuthenticationPrincipal GroupPrincipal principal) throws Exception {
        GetGroupDetailDTO group = groupService.getGroup(name, principal.getId());
        return ResponseEntity.ok(group);
    }
}
