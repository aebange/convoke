package com.convoke.models.groups;

import java.util.List;

public class CreateGroupDTO {
    private String name;
    private String password;
    private String adminPassphrase;
    private List<CreateGroupMemberDTO> members;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getAdminPassphrase() { return adminPassphrase; }
    public void setAdminPassphrase(String adminPassphrase) { this.adminPassphrase = adminPassphrase; }

    public List<CreateGroupMemberDTO> getMembers() { return members; }
    public void setMembers(List<CreateGroupMemberDTO> members) { this.members = members; }

    @Override
    public String toString() {
        int memberCount = members != null ? members.size() : 0;
        return "CreateGroupDTO{name='" + name + "', memberCount=" + memberCount + "}";
    }
}
