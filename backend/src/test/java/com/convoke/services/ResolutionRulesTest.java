package com.convoke.services;

import com.convoke.services.ResolutionRules.CandidateDate;
import com.convoke.services.ResolutionRules.ConsensusRule;
import com.convoke.services.ResolutionRules.Decision;
import com.convoke.services.ResolutionRules.Method;
import com.convoke.services.ResolutionRules.Mode;
import com.convoke.services.ResolutionRules.Settings;
import com.convoke.services.ResolutionRules.TieBreak;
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

    private static Settings allYes(TieBreak tieBreak) {
        return new Settings(ConsensusRule.ALL_YES, true, tieBreak);
    }

    private static Settings mostVotes(boolean earlyEndEnabled, TieBreak tieBreak) {
        return new Settings(ConsensusRule.MOST_VOTES, earlyEndEnabled, tieBreak);
    }

    @Test
    void mostVotesWinsAtCutoff() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 1, 20, 3, 30, 2),
                6,
                10,
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(20, Method.CUTOFF)), decision);
    }

    @Test
    void consensusEndsEarlyWhenEveryMemberVotesYesOnADate() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(20, 3),
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(20, Method.CONSENSUS)), decision);
    }

    @Test
    void noEarlyEndWhenOneMemberLacksAYes() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(10, 2, 20, 1),
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertTrue(decision.isEmpty());
    }

    @Test
    void cutoffTieGoesToTheEarliestDate() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(30, 2, 20, 2, 10, 0),
                4,
                30,
                2,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(20, Method.CUTOFF)), decision);
    }

    @Test
    void consensusTieGoesToTheEarliestDate() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(30, 2, 20, 2),
                2,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(20, Method.CONSENSUS)), decision);
    }

    @Test
    void manualModeNeverAutoResolvesAtConsensus() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(10, 3),
                3,
                Mode.MANUAL,
                Settings.DEFAULTS);

        assertTrue(decision.isEmpty());
    }

    @Test
    void manualModeNeverAutoResolvesAtCutoff() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 3),
                3,
                10,
                3,
                Mode.MANUAL,
                Settings.DEFAULTS);

        assertTrue(decision.isEmpty());
    }

    @Test
    void zeroVotesResolvesToTheDefaultDate() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(),
                0,
                30,
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(30, Method.NO_VOTES)), decision);
    }

    @Test
    void votesButNoAffirmativeVotesGoesToTheEarliestDate() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 0, 20, 0),
                2,
                30,
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(10, Method.CUTOFF)), decision);
    }

    @Test
    void zeroMembersNeverReachConsensus() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(),
                0,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertTrue(decision.isEmpty());
    }

    @Test
    void affirmativeResponseIsTheFirstOption() {
        assertEquals(0, ResolutionRules.affirmativePosition());
    }

    @Test
    void allYesAtCutoffRequiresEveryMember() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 2, 20, 2, 30, 3),
                7,
                20,
                3,
                Mode.AUTOMATIC,
                allYes(TieBreak.EARLIEST));

        assertEquals(Optional.of(new Decision(30, Method.CUTOFF)), decision);
    }

    @Test
    void allYesWithNoQualifyingDateFallsBackToDefaultDateWithNoConsensusMethod() {
        Optional<Decision> withDefault = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 2, 20, 1),
                3,
                20,
                3,
                Mode.AUTOMATIC,
                allYes(TieBreak.EARLIEST));

        assertEquals(Optional.of(new Decision(20, Method.NO_CONSENSUS)), withDefault);

        Optional<Decision> withoutDefault = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 2, 20, 1),
                3,
                null,
                3,
                Mode.AUTOMATIC,
                allYes(TieBreak.LATEST));

        assertEquals(Optional.of(new Decision(10, Method.NO_CONSENSUS)), withoutDefault);
    }

    @Test
    void mostVotesRuleIsDefaultAndUnchanged() {
        assertEquals(ConsensusRule.MOST_VOTES, Settings.DEFAULTS.consensusRule());
        assertEquals(true, Settings.DEFAULTS.earlyEndEnabled());
        assertEquals(TieBreak.EARLIEST, Settings.DEFAULTS.tieBreak());

        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(10, 2, 20, 1),
                3,
                30,
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(10, Method.CUTOFF)), decision);
    }

    @Test
    void earlyEndDisabledNeverEndsEarly() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(20, 3),
                3,
                Mode.AUTOMATIC,
                mostVotes(false, TieBreak.EARLIEST));

        assertTrue(decision.isEmpty());
    }

    @Test
    void earlyEndEnabledEndsEarlyOnSharedYes() {
        Optional<Decision> decision = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(20, 3),
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(20, Method.CONSENSUS)), decision);
    }

    @Test
    void latestTieBreakPicksLatestDateAtCutoff() {
        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(20, 2, 30, 2),
                4,
                20,
                3,
                Mode.AUTOMATIC,
                mostVotes(true, TieBreak.LATEST));

        assertEquals(Optional.of(new Decision(30, Method.CUTOFF)), decision);
    }

    @Test
    void earliestTieBreakIsDefault() {
        assertEquals(TieBreak.EARLIEST, Settings.DEFAULTS.tieBreak());

        Optional<Decision> decision = ResolutionRules.resolveAtCutoff(
                candidates,
                Map.of(20, 2, 30, 2),
                4,
                30,
                3,
                Mode.AUTOMATIC,
                Settings.DEFAULTS);

        assertEquals(Optional.of(new Decision(20, Method.CUTOFF)), decision);
    }

    @Test
    void tieBreakAppliesToMultipleAllYesDatesAtEarlyEnd() {
        Optional<Decision> latest = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(20, 3, 30, 3),
                3,
                Mode.AUTOMATIC,
                allYes(TieBreak.LATEST));
        Optional<Decision> earliest = ResolutionRules.resolveEarlyEnd(
                candidates,
                Map.of(20, 3, 30, 3),
                3,
                Mode.AUTOMATIC,
                allYes(TieBreak.EARLIEST));

        assertEquals(Optional.of(new Decision(30, Method.CONSENSUS)), latest);
        assertEquals(Optional.of(new Decision(20, Method.CONSENSUS)), earliest);
    }

    @Test
    void leadingDateHonoursRuleAndTieBreak() {
        assertEquals(Optional.of(20), ResolutionRules.leadingDate(
                candidates, Map.of(10, 1, 20, 2, 30, 2), 3, mostVotes(true, TieBreak.EARLIEST)));
        assertEquals(Optional.of(30), ResolutionRules.leadingDate(
                candidates, Map.of(10, 1, 20, 2, 30, 2), 3, mostVotes(true, TieBreak.LATEST)));

        assertEquals(Optional.of(20), ResolutionRules.leadingDate(
                candidates, Map.of(20, 3, 30, 3), 3, allYes(TieBreak.EARLIEST)));
        assertEquals(Optional.of(30), ResolutionRules.leadingDate(
                candidates, Map.of(20, 3, 30, 3), 3, allYes(TieBreak.LATEST)));

        assertTrue(ResolutionRules.leadingDate(
                candidates, Map.of(20, 2), 3, allYes(TieBreak.EARLIEST)).isEmpty());
        assertTrue(ResolutionRules.leadingDate(
                candidates, Map.of(10, 0), 3, Settings.DEFAULTS).isEmpty());
    }

    @Test
    void manualModeStillNeverAutoResolves() {
        Settings settings = allYes(TieBreak.EARLIEST);

        assertTrue(ResolutionRules.resolveEarlyEnd(
                candidates, Map.of(10, 3), 3, Mode.MANUAL, settings).isEmpty());
        assertTrue(ResolutionRules.resolveAtCutoff(
                candidates, Map.of(10, 3), 3, 10, 3, Mode.MANUAL, settings).isEmpty());
    }
}
