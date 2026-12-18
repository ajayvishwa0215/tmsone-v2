package com.tmsone.platform.iam;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public record CurrentUser(UUID id, String username, String displayName, String passwordHash,
                          boolean platformAdmin, String status, long authRevision) implements UserDetails {
    public CurrentUser sessionPrincipal() {
        return new CurrentUser(id, username, displayName, null, platformAdmin, status, authRevision);
    }
    @Override public Collection<? extends GrantedAuthority> getAuthorities() { return List.of(); }
    @Override public String getPassword() { return passwordHash; }
    @Override public String getUsername() { return username; }
    @Override public boolean isAccountNonExpired() { return true; }
    @Override public boolean isAccountNonLocked() { return "ACTIVE".equals(status); }
    @Override public boolean isCredentialsNonExpired() { return true; }
    @Override public boolean isEnabled() { return "ACTIVE".equals(status); }
}
