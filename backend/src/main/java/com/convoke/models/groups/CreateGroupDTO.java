package com.convoke.models.groups;

import java.util.List;

public class CreateGroupDTO {
    private String name;
    private String password;
    private String adminPassphrase;
    private List<String> memberNames;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getAdminPassphrase() { return adminPassphrase; }
    public void setAdminPassphrase(String adminPassphrase) { this.adminPassphrase = adminPassphrase; }

    public List<String> getMemberNames() { return memberNames; }
    public void setMemberNames(List<String> memberNames) { this.memberNames = memberNames; }

    @Override
    public String toString() {
        int memberCount = memberNames != null ? memberNames.size() : 0;
        return "CreateGroupDTO{name='" + name + "', memberCount=" + memberCount + "}";
    }
}
