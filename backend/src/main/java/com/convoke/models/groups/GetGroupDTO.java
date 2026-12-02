package com.convoke.models.groups;

import com.convoke.models.members.GetMemberDTO;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

public class GetGroupDTO {
    private int id;
    private String name;
    private LocalDateTime createdAt;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<GetMemberDTO> members;

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public List<GetMemberDTO> getMembers() { return members; }
    public void setMembers(List<GetMemberDTO> members) { this.members = members; }
}
