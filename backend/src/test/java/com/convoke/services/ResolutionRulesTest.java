package com.convoke.services;

import com.convoke.services.ResolutionRules.CandidateDate;
import com.convoke.services.ResolutionRules.Decision;
import com.convoke.services.ResolutionRules.Method;
import com.convoke.services.ResolutionRules.Mode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResolutionRulesTest {

    private static final LocalDate FIRST = LocalDate.of(2027, 1, 10);
    private static final LocalDate SECOND = LocalDate.of(2027, 1, 11);
    private static final LocalDate THIRD = LocalDate.of(2027, 1, 12);

    private final List<CandidateDate> candidates = List.of(
            new CandidateDate(10, FIRST),
            new CandidateDate(20, SECOND),
            new CandidateDate(30, THIRD));

    @Test
    void mostVotesWinsAtCutoff() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 1, 20, 3, 30, 2),
                6,
                10,
                Mode.AUTOMATIC);

        assertEquals(Optional.of(new Decision(20, Method.CUTOFF)), decision);
    }

    @Test
    void consensusEndsEarlyWhenEveryMemberVotesYesOnADate() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(20, 3),
                3,
                Mode.AUTOMATIC);

        assertEquals(Optional.of(new Decision(20, Method.CONSENSUS)), decision);
    }

    @Test
    void noEarlyEndWhenOneMemberLacksAYes() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(10, 2, 20, 1),
                3,
                Mode.AUTOMATIC);

        assertTrue(decision.isEmpty());
    }

    @Test
    void cutoffTieGoesToTheEarliestDate() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(30, 2, 20, 2, 10, 0),
                4,
                30,
                Mode.AUTOMATIC);

        assertEquals(Optional.of(new Decision(20, Method.CUTOFF)), decision);
    }

    @Test
    void consensusTieGoesToTheEarliestDate() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(30, 2, 20, 2),
                2,
                Mode.AUTOMATIC);

        assertEquals(Optional.of(new Decision(20, Method.CONSENSUS)), decision);
    }

    @Test
    void manualModeNeverAutoResolvesAtConsensus() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(10, 3),
                3,
                Mode.MANUAL);

        assertTrue(decision.isEmpty());
    }

    @Test
    void manualModeNeverAutoResolvesAtCutoff() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 3),
                3,
                10,
                Mode.MANUAL);

        assertTrue(decision.isEmpty());
    }

    @Test
    void zeroVotesResolvesToTheDefaultDate() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(),
                0,
                30,
                Mode.AUTOMATIC);

        assertEquals(Optional.of(new Decision(30, Method.NO_VOTES)), decision);
    }

    @Test
    void votesButNoAffirmativeVotesGoesToTheEarliestDate() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 0, 20, 0),
                2,
                30,
                Mode.AUTOMATIC);

        assertEquals(Optional.of(new Decision(10, Method.CUTOFF)), decision);
    }

    @Test
    void zeroMembersNeverReachConsensus() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(),
                0,
                Mode.AUTOMATIC);

        assertTrue(decision.isEmpty());
    }

    @Test
    void affirmativeResponseIsTheFirstOption() {
        assertEquals(0, ResolutionRules.affirmativePosition());
    }
}
