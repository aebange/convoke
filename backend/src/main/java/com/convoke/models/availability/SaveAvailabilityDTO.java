package com.convoke.models.availability;

import java.time.LocalDate;
import java.time.LocalTime;

public class SaveAvailabilityDTO {
    private AvailabilityKind kind;
    private AvailabilityStatus status = AvailabilityStatus.FREE;
    private LocalDate date;
    private Integer dayOfWeek;
    private LocalTime startTime;
    private LocalTime endTime;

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
}
