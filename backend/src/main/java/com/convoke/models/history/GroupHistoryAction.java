package com.convoke.models.history;

/**
 * Backend-defined action codes for the member-facing group activity history.
 * Feature issues add the codes they emit; clients never supply raw action text.
 */
public enum GroupHistoryAction {
    MEMBER_ADDED,
    GROUP_RENAMED,
    GROUP_PASSWORD_CHANGED,
    ADMIN_PASSPHRASE_CHANGED,
    MEMBER_REMOVED,
    MEMBER_TIMEZONE_CHANGED,
    GROUP_DELETED,
    AVAILABILITY_ADDED,
    AVAILABILITY_UPDATED,
    AVAILABILITY_REMOVED,
    EVENT_CREATED,
    EVENT_DATE_ADDED,
    EVENT_VOTE_CAST,
    EVENT_DATE_CONFIRMED,
    EVENT_RSVP_SET,
    EVENT_CANCELLED,
    EVENT_UPDATED,
    EVENT_VOTES_RESET
}
