package com.convoke.models.members;

/**
 * The member attributed as the actor of a write request. It is resolved from the
 * {@code X-Convoke-Member} header and validated against the authenticated group. It is
 * used for attribution only and must never grant or widen authorization.
 */
public record ActingMember(int memberId, String displayName, String timeZone) {
}
