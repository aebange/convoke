package com.convoke.models.events;

import java.time.Instant;
import java.util.List;

public class VotingConfigDTO {
    private Instant votingCutoff;
    private List<String> responseOptions;
    private List<Integer> responseOptionIds;
    private String resolutionMode;
    private Boolean membersCanAddDates;
    private String consensusRule;
    private Boolean earlyEndEnabled;
    private String tieBreak;

    public Instant getVotingCutoff() { return votingCutoff; }
    public void setVotingCutoff(Instant votingCutoff) { this.votingCutoff = votingCutoff; }

    public List<String> getResponseOptions() { return responseOptions; }
    public void setResponseOptions(List<String> responseOptions) { this.responseOptions = responseOptions; }

    public List<Integer> getResponseOptionIds() { return responseOptionIds; }
    public void setResponseOptionIds(List<Integer> responseOptionIds) { this.responseOptionIds = responseOptionIds; }

    public String getResolutionMode() { return resolutionMode; }
    public void setResolutionMode(String resolutionMode) { this.resolutionMode = resolutionMode; }

    public Boolean getMembersCanAddDates() { return membersCanAddDates; }
    public void setMembersCanAddDates(Boolean membersCanAddDates) { this.membersCanAddDates = membersCanAddDates; }

    public String getConsensusRule() { return consensusRule; }
    public void setConsensusRule(String consensusRule) { this.consensusRule = consensusRule; }

    public Boolean getEarlyEndEnabled() { return earlyEndEnabled; }
    public void setEarlyEndEnabled(Boolean earlyEndEnabled) { this.earlyEndEnabled = earlyEndEnabled; }

    public String getTieBreak() { return tieBreak; }
    public void setTieBreak(String tieBreak) { this.tieBreak = tieBreak; }
}
