package com.convoke.models.availability;

import java.time.LocalDate;
import java.time.LocalTime;

public class GetAvailabilityDTO {
    private int id;
    private int memberId;
    private String displayName;
    private AvailabilityKind kind;
    private AvailabilityStatus status;
    private LocalDate date;
    private Integer dayOfWeek;
    private LocalTime startTime;
    private LocalTime endTime;
    private LocalDate endDate;
    private Integer endDayOfWeek;
    private String timeZone;

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public int getMemberId() { return memberId; }
    public void setMemberId(int memberId) { this.memberId = memberId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public AvailabilityKind getKind() { return kind; }
    public void setKind(AvailabilityKind kind) { this.kind = kind; }

    public AvailabilityStatus getStatus() { return status; }
    public void setStatus(AvailabilityStatus status) { this.status = status; }

    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }

    public Integer getDayOfWeek() { return dayOfWeek; }
    public void setDayOfWeek(Integer dayOfWeek) { this.dayOfWeek = dayOfWeek; }

    public LocalTime getStartTime() { return startTime; }
    public void setStartTime(LocalTime startTime) { this.startTime = startTime; }

    public LocalTime getEndTime() { return endTime; }
    public void setEndTime(LocalTime endTime) { this.endTime = endTime; }

    public LocalDate getEndDate() { return endDate; }
    public void setEndDate(LocalDate endDate) { this.endDate = endDate; }

    public Integer getEndDayOfWeek() { return endDayOfWeek; }
    public void setEndDayOfWeek(Integer endDayOfWeek) { this.endDayOfWeek = endDayOfWeek; }

    public String getTimeZone() { return timeZone; }
    public void setTimeZone(String timeZone) { this.timeZone = timeZone; }
}
