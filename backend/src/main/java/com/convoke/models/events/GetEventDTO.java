package com.convoke.models.events;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

public class GetEventDTO {
    private int id;
    private String title;
    private String description;
    private String status;
    private String location;
    private boolean allDay;
    private LocalTime startTime;
    private LocalTime endTime;
    private String timeZone;
    private int createdById;
    private String createdByName;
    private LocalDateTime createdAt;
    private VotingConfigDTO votingConfig;
    private Integer defaultDateId;
    private Integer confirmedDateId;
    private Instant confirmedAt;
    private String resolutionMethod;
    private Integer leadingDateId;
    private Instant cancelledAt;
    private String cancelledBy;
    private boolean archived;
    private List<GetEventDateDTO> dates;
    private List<GetEventRsvpDTO> rsvps;

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public boolean isAllDay() { return allDay; }
    public void setAllDay(boolean allDay) { this.allDay = allDay; }

    public LocalTime getStartTime() { return startTime; }
    public void setStartTime(LocalTime startTime) { this.startTime = startTime; }

    public LocalTime getEndTime() { return endTime; }
    public void setEndTime(LocalTime endTime) { this.endTime = endTime; }

    public String getTimeZone() { return timeZone; }
    public void setTimeZone(String timeZone) { this.timeZone = timeZone; }

    public int getCreatedById() { return createdById; }
    public void setCreatedById(int createdById) { this.createdById = createdById; }

    public String getCreatedByName() { return createdByName; }
    public void setCreatedByName(String createdByName) { this.createdByName = createdByName; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public VotingConfigDTO getVotingConfig() { return votingConfig; }
    public void setVotingConfig(VotingConfigDTO votingConfig) { this.votingConfig = votingConfig; }

    public Integer getDefaultDateId() { return defaultDateId; }
    public void setDefaultDateId(Integer defaultDateId) { this.defaultDateId = defaultDateId; }

    public Integer getConfirmedDateId() { return confirmedDateId; }
    public void setConfirmedDateId(Integer confirmedDateId) { this.confirmedDateId = confirmedDateId; }

    public Instant getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(Instant confirmedAt) { this.confirmedAt = confirmedAt; }

    public String getResolutionMethod() { return resolutionMethod; }
    public void setResolutionMethod(String resolutionMethod) { this.resolutionMethod = resolutionMethod; }

    public Integer getLeadingDateId() { return leadingDateId; }
    public void setLeadingDateId(Integer leadingDateId) { this.leadingDateId = leadingDateId; }

    public Instant getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(Instant cancelledAt) { this.cancelledAt = cancelledAt; }

    public String getCancelledBy() { return cancelledBy; }
    public void setCancelledBy(String cancelledBy) { this.cancelledBy = cancelledBy; }

    public boolean isArchived() { return archived; }
    public void setArchived(boolean archived) { this.archived = archived; }

    public List<GetEventDateDTO> getDates() { return dates; }
    public void setDates(List<GetEventDateDTO> dates) { this.dates = dates; }

    public List<GetEventRsvpDTO> getRsvps() { return rsvps; }
    public void setRsvps(List<GetEventRsvpDTO> rsvps) { this.rsvps = rsvps; }
}
