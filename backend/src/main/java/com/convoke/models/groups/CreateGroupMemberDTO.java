package com.convoke.models.groups;

public class CreateGroupMemberDTO {
    private String displayName;
    private String timeZone;

    public CreateGroupMemberDTO() {
    }

    public CreateGroupMemberDTO(String displayName, String timeZone) {
        this.displayName = displayName;
        this.timeZone = timeZone;
    }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getTimeZone() { return timeZone; }
    public void setTimeZone(String timeZone) { this.timeZone = timeZone; }

    @Override
    public String toString() {
        return "CreateGroupMemberDTO{displayName='" + displayName + "', timeZone='" + timeZone + "'}";
    }
}
