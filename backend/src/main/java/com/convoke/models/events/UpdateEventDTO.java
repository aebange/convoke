package com.convoke.models.events;

import java.time.LocalTime;

public class UpdateEventDTO {
    private String title;
    private String description;
    private String location;
    private Boolean allDay;
    private LocalTime startTime;
    private LocalTime endTime;
    private VotingConfigDTO votingConfig;
    private boolean acknowledgeVoteReset;

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public Boolean getAllDay() { return allDay; }
    public void setAllDay(Boolean allDay) { this.allDay = allDay; }

    public LocalTime getStartTime() { return startTime; }
    public void setStartTime(LocalTime startTime) { this.startTime = startTime; }

    public LocalTime getEndTime() { return endTime; }
    public void setEndTime(LocalTime endTime) { this.endTime = endTime; }

    public VotingConfigDTO getVotingConfig() { return votingConfig; }
    public void setVotingConfig(VotingConfigDTO votingConfig) { this.votingConfig = votingConfig; }

    public boolean isAcknowledgeVoteReset() { return acknowledgeVoteReset; }
    public void setAcknowledgeVoteReset(boolean acknowledgeVoteReset) {
        this.acknowledgeVoteReset = acknowledgeVoteReset;
    }
}
