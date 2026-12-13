package com.convoke.models.availability;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * Resolved availability for every member of a group over a date range. Members and
 * dates without entries are included so the client can render the grid as-is.
 */
public class GetAvailabilitySummaryDTO {
    private LocalDate from;
    private LocalDate to;
    private List<MemberSummary> members;

    public LocalDate getFrom() { return from; }
    public void setFrom(LocalDate from) { this.from = from; }

    public LocalDate getTo() { return to; }
    public void setTo(LocalDate to) { this.to = to; }

    public List<MemberSummary> getMembers() { return members; }
    public void setMembers(List<MemberSummary> members) { this.members = members; }

    public static class MemberSummary {
        private int memberId;
        private String displayName;
        private List<DaySummary> days;

        public int getMemberId() { return memberId; }
        public void setMemberId(int memberId) { this.memberId = memberId; }

        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }

        public List<DaySummary> getDays() { return days; }
        public void setDays(List<DaySummary> days) { this.days = days; }
    }

    public static class DaySummary {
        private LocalDate date;
        private AvailabilityDayStatus status;
        private List<WindowSummary> windows;

        public LocalDate getDate() { return date; }
        public void setDate(LocalDate date) { this.date = date; }

        public AvailabilityDayStatus getStatus() { return status; }
        public void setStatus(AvailabilityDayStatus status) { this.status = status; }

        public List<WindowSummary> getWindows() { return windows; }
        public void setWindows(List<WindowSummary> windows) { this.windows = windows; }
    }

    public static class WindowSummary {
        private LocalTime startTime;
        private LocalTime endTime;
        private AvailabilityStatus status;

        public LocalTime getStartTime() { return startTime; }
        public void setStartTime(LocalTime startTime) { this.startTime = startTime; }

        public LocalTime getEndTime() { return endTime; }
        public void setEndTime(LocalTime endTime) { this.endTime = endTime; }

        public AvailabilityStatus getStatus() { return status; }
        public void setStatus(AvailabilityStatus status) { this.status = status; }
    }
}
