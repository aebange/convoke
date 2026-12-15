package com.convoke.models.events;

import java.time.LocalDate;

public class AddEventDateDTO {
    private LocalDate date;

    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
}
