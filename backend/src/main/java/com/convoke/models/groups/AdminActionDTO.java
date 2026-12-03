package com.convoke.models.groups;

public class AdminActionDTO {
    private String adminPassphrase;
    private Integer actorMemberId;

    public String getAdminPassphrase() {
        return adminPassphrase;
    }

    public void setAdminPassphrase(String adminPassphrase) {
        this.adminPassphrase = adminPassphrase;
    }

    public Integer getActorMemberId() {
        return actorMemberId;
    }

    public void setActorMemberId(Integer actorMemberId) {
        this.actorMemberId = actorMemberId;
    }

    @Override
    public String toString() {
        return "AdminActionDTO{actorMemberId=" + actorMemberId + "}";
    }
}
