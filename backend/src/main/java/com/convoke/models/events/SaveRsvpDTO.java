package com.convoke.models.events;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public class SaveRsvpDTO {
    @NotBlank(message = "An RSVP status is required")
    private String status;

    @Min(value = 0, message = "Guest count must be between 0 and 10")
    @Max(value = 10, message = "Guest count must be between 0 and 10")
    private Integer guestCount = 0;

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Integer getGuestCount() { return guestCount; }
    public void setGuestCount(Integer guestCount) { this.guestCount = guestCount; }
}
