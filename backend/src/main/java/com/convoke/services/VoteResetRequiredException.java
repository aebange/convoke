package com.convoke.services;

public class VoteResetRequiredException extends RuntimeException {

    public static final String CODE = "VOTE_RESET_REQUIRED";

    private final int voteCount;

    public VoteResetRequiredException(int voteCount) {
        super("Changing response options will erase " + voteCount
                + (voteCount == 1 ? " vote" : " votes"));
        this.voteCount = voteCount;
    }

    public int getVoteCount() {
        return voteCount;
    }
}
