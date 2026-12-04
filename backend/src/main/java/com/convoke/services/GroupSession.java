package com.convoke.services;

/**
 * Internal carrier for a group's session identity after a mutation that rotates its
 * session version. Never serialized as a DTO.
 */
public record GroupSession(int id, String name, String sessionVersion) {
}
