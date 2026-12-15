package com.convoke.models.events;

import java.time.LocalDate;
import java.util.List;

public class GetEventDateDTO {
    private int id;
    private LocalDate date;
    private String addedByName;
    private List<GetEventDateVoteDTO> votes;

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }

    public String getAddedByName() { return addedByName; }
    public void setAddedByName(String addedByName) { this.addedByName = addedByName; }

    public List<GetEventDateVoteDTO> getVotes() { return votes; }
    public void setVotes(List<GetEventDateVoteDTO> votes) { this.votes = votes; }
}
