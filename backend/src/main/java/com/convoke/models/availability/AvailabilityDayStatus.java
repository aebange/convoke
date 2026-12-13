package com.convoke.models.availability;

/**
 * The resolved availability of one member on one date. PARTIAL means the date has a
 * day-level status but at least one timed block of the opposite status, or only timed
 * blocks without a day-level status. NONE means no entry applies to the date.
 */
public enum AvailabilityDayStatus {
    FREE,
    BUSY,
    PARTIAL,
    NONE
}
