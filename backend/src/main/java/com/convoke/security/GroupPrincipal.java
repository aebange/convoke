package com.convoke.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * Authenticated principal representing a group. The group name is the username and the
 * BCrypt password hash is the credential.
 */
public class GroupPrincipal implements UserDetails {

    private final int id;
    private final String name;
    private final String passwordHash;
    private final String sessionVersion;

    public GroupPrincipal(int id, String name, String passwordHash) {
        this(id, name, passwordHash, null);
    }

    public GroupPrincipal(int id, String name, String passwordHash, String sessionVersion) {
        this.id = id;
        this.name = name;
        this.passwordHash = passwordHash;
        this.sessionVersion = sessionVersion;
    }

    public int getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getSessionVersion() {
        return sessionVersion;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_GROUP"));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return name;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }
}
