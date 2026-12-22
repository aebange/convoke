package com.convoke.security;

public class AdminThrottledException extends RuntimeException {

    private final long retryAfterSeconds;

    public AdminThrottledException(long retryAfterSeconds) {
        super("Too many failed attempts. Try again later.");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
