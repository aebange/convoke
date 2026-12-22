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
        NO_CONSENSUS,
        MANUAL
    }

    public enum ConsensusRule {
        MOST_VOTES,
        ALL_YES
    }

    public enum TieBreak {
        EARLIEST,
        LATEST
    }

    public record Settings(ConsensusRule consensusRule, boolean earlyEndEnabled, TieBreak tieBreak) {

        public static final Settings DEFAULTS = new Settings(
                ConsensusRule.MOST_VOTES, true, TieBreak.EARLIEST);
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
     * Early end: in automatic mode, when enabled, a date that every current member can
     * make ends voting immediately. The tie-break decides which qualifying date wins.
     */
    public static Optional<Decision> resolveEarlyEnd(List<CandidateDate> candidates,
                                                      Map<Integer, Integer> affirmativeCounts,
                                                      int memberCount,
                                                      Mode mode,
                                                      Settings settings) {
        if (mode != Mode.AUTOMATIC || memberCount <= 0 || !settings.earlyEndEnabled()) {
            return Optional.empty();
        }
        return candidates.stream()
                .filter(candidate -> affirmativeCounts.getOrDefault(candidate.id(), 0) > 0)
                .filter(candidate -> affirmativeCounts.getOrDefault(candidate.id(), 0) == memberCount)
                .min(dateOrder(settings.tieBreak()))
                .map(candidate -> new Decision(candidate.id(), Method.CONSENSUS));
    }

    /**
     * Cutoff resolution: in automatic mode, the consensus rule picks the winner and the
     * tie-break orders equal candidates. With no votes at all, the proposer's default
     * date wins.
     */
    public static Optional<Decision> resolveAtCutoff(List<CandidateDate> candidates,
                                                      Map<Integer, Integer> affirmativeCounts,
                                                      int totalVotes,
                                                      Integer defaultDateId,
                                                      int memberCount,
                                                      Mode mode,
                                                      Settings settings) {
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

        if (settings.consensusRule() == ConsensusRule.ALL_YES) {
            if (memberCount > 0) {
                Optional<CandidateDate> qualifying = candidates.stream()
                        .filter(candidate -> affirmativeCounts.getOrDefault(candidate.id(), 0) == memberCount)
                        .min(dateOrder(settings.tieBreak()));
                if (qualifying.isPresent()) {
                    return Optional.of(new Decision(qualifying.get().id(), Method.CUTOFF));
                }
            }
            Integer fallbackId = defaultDateId;
            if (fallbackId == null) {
                fallbackId = candidates.stream()
                        .min(dateOrder(TieBreak.EARLIEST))
                        .map(CandidateDate::id)
                        .orElse(null);
            }
            if (fallbackId == null) {
                return Optional.empty();
            }
            return Optional.of(new Decision(fallbackId, Method.NO_CONSENSUS));
        }

        Comparator<CandidateDate> ranking = Comparator
                .comparingInt((CandidateDate candidate) -> affirmativeCounts.getOrDefault(candidate.id(), 0))
                .reversed()
                .thenComparing(dateOrder(settings.tieBreak()));
        return candidates.stream()
                .min(ranking)
                .map(candidate -> new Decision(candidate.id(), Method.CUTOFF));
    }

    /**
     * The date shown as leading for a proposed manual event: the consensus rule and
     * tie-break pick among the dates with affirmative votes. Returns empty when there
     * are no affirmative votes, or no qualifying date under ALL_YES.
     */
    public static Optional<Integer> leadingDate(List<CandidateDate> candidates,
                                                 Map<Integer, Integer> affirmativeCounts,
                                                 int memberCount,
                                                 Settings settings) {
        boolean anyAffirmative = candidates.stream()
                .anyMatch(candidate -> affirmativeCounts.getOrDefault(candidate.id(), 0) > 0);
        if (!anyAffirmative) {
            return Optional.empty();
        }
        if (settings.consensusRule() == ConsensusRule.ALL_YES) {
            if (memberCount <= 0) {
                return Optional.empty();
            }
            return candidates.stream()
                    .filter(candidate -> affirmativeCounts.getOrDefault(candidate.id(), 0) == memberCount)
                    .min(dateOrder(settings.tieBreak()))
                    .map(CandidateDate::id);
        }
        Comparator<CandidateDate> ranking = Comparator
                .comparingInt((CandidateDate candidate) -> affirmativeCounts.getOrDefault(candidate.id(), 0))
                .reversed()
                .thenComparing(dateOrder(settings.tieBreak()));
        return candidates.stream()
                .min(ranking)
                .map(CandidateDate::id);
    }

    private static Comparator<CandidateDate> dateOrder(TieBreak tieBreak) {
        Comparator<CandidateDate> byDate = Comparator.comparing(CandidateDate::date);
        if (tieBreak == TieBreak.LATEST) {
            byDate = byDate.reversed();
        }
        return byDate.thenComparingInt(CandidateDate::id);
    }

    public static Mode parseMode(String value) {
        return Mode.valueOf(value);
    }

    public static String confirmationDetails(LocalDate date, Method method) {
        return date + " (" + method.name() + ")";
    }
}
