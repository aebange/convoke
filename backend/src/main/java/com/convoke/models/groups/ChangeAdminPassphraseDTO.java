package com.convoke.models.groups;

public class ChangeAdminPassphraseDTO extends AdminActionDTO {
    private String newAdminPassphrase;

    public String getNewAdminPassphrase() {
        return newAdminPassphrase;
    }

    public void setNewAdminPassphrase(String newAdminPassphrase) {
        this.newAdminPassphrase = newAdminPassphrase;
    }
}
