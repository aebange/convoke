package com.convoke.models.availability;

/**
 * The detail level of an availability entry.
 * DAY covers a whole date, BLOCK covers a time range on a date, and WEEKLY is a
 * recurring pattern for one ISO weekday (1 = Monday).
 */
public enum AvailabilityKind {
    DAY,
    BLOCK,
    WEEKLY
}
