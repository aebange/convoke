package com.convoke.models.groups;

import com.convoke.models.members.GetMemberDTO;

import java.time.LocalDateTime;
import java.util.List;

public class GetGroupDetailDTO {
    private int id;
    private String name;
    private LocalDateTime createdAt;
    private List<GetMemberDTO> members;
    private List<GetGroupEventDTO> events;

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public List<GetMemberDTO> getMembers() { return members; }
    public void setMembers(List<GetMemberDTO> members) { this.members = members; }

    public List<GetGroupEventDTO> getEvents() { return events; }
    public void setEvents(List<GetGroupEventDTO> events) { this.events = events; }
}
