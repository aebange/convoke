package com.convoke.services;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Pure decision rules for resolving an event's candidate dates. No database access
 * and no side effects: callers supply the tallies and persist the returned decision.
 */
public final class ResolutionRules {

    public static final int AFFIRMATIVE_POSITION = 0;

    public enum Mode {
        AUTOMATIC,
        MANUAL
    }

    public enum Method {
        SINGLE_DATE,
        CONSENSUS,
        CUTOFF,
        NO_VOTES,
        MANUAL
    }

    public record CandidateDate(int id, LocalDate date) {
    }

    public record Decision(int dateId, Method method) {
    }

    private ResolutionRules() {
    }

    /**
     * The affirmative response is the first response option (position 0, "Yes" by default).
     */
    public static int affirmativePosition() {
        return AFFIRMATIVE_POSITION;
    }

    /**
     * Early end: in automatic mode, a date that every current member can make ends
     * voting immediately. The earliest such date wins.
     */
    public static Optional<Decision> resolveEarlyEnd(List<CandidateDate> candidates,
                                                      Map<Integer, Integer> affirmativeCounts,
                                                      int memberCount,
                                                      Mode mode) {
        if (mode != Mode.AUTOMATIC || memberCount <= 0) {
            return Optional.empty();
        }
        return candidates.stream()
                .filter(candidate -> affirmativeCounts.getOrDefault(candidate.id(), 0) > 0)
                .filter(candidate -> affirmativeCounts.getOrDefault(candidate.id(), 0) == memberCount)
                .min(Comparator.comparing(CandidateDate::date).thenComparingInt(CandidateDate::id))
                .map(candidate -> new Decision(candidate.id(), Method.CONSENSUS));
    }

    /**
     * Cutoff resolution: in automatic mode, the date with the most affirmative votes
     * wins; ties go to the earliest date. With no votes at all, the proposer's default
     * date wins.
     */
    public static Optional<Decision> resolveAtCutoff(List<CandidateDate> candidates,
                                                      Map<Integer, Integer> affirmativeCounts,
                                                      int totalVotes,
                                                      Integer defaultDateId,
                                                      Mode mode) {
        if (mode != Mode.AUTOMATIC) {
            return Optional.empty();
        }
        if (totalVotes <= 0) {
            Integer winnerId = defaultDateId;
            if (winnerId == null) {
                winnerId = candidates.stream()
                        .min(Comparator.comparing(CandidateDate::date).thenComparingInt(CandidateDate::id))
                        .map(CandidateDate::id)
                        .orElse(null);
            }
            if (winnerId == null) {
                return Optional.empty();
            }
            return Optional.of(new Decision(winnerId, Method.NO_VOTES));
        }

        Comparator<CandidateDate> ranking = Comparator
                .comparingInt((CandidateDate candidate) -> affirmativeCounts.getOrDefault(candidate.id(), 0))
                .reversed()
                .thenComparing(CandidateDate::date)
                .thenComparingInt(CandidateDate::id);
        return candidates.stream()
                .min(ranking)
                .map(candidate -> new Decision(candidate.id(), Method.CUTOFF));
    }

    public static Mode parseMode(String value) {
        return Mode.valueOf(value);
    }

    public static String confirmationDetails(LocalDate date, Method method) {
        return date + " (" + method.name() + ")";
    }
}
