package com.convoke.models.events;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public class SaveEventDTO {
    private String title;
    private String description;
    private String location;
    private Boolean allDay;
    private LocalTime startTime;
    private LocalTime endTime;
    private VotingConfigDTO votingConfig;
    private List<LocalDate> dates;
    private LocalDate defaultDate;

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

    public List<LocalDate> getDates() { return dates; }
    public void setDates(List<LocalDate> dates) { this.dates = dates; }

    public LocalDate getDefaultDate() { return defaultDate; }
    public void setDefaultDate(LocalDate defaultDate) { this.defaultDate = defaultDate; }
}
