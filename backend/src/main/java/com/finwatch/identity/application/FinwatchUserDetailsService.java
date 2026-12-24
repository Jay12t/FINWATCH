package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
public class FinwatchUserDetailsService implements UserDetailsService {
    private final JdbcIdentityRepository repository;

    public FinwatchUserDetailsService(JdbcIdentityRepository repository) {
        this.repository = repository;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        return repository.findUserByEmail(username.trim().toLowerCase(Locale.ROOT))
                .map(user -> new FinwatchUserPrincipal(
                        user.id(),
                        user.tenantId(),
                        user.email(),
                        user.displayName(),
                        user.passwordHash(),
                        user.role(),
                        user.credentialVersion(),
                        "ACTIVE".equals(user.status())))
                .orElseThrow(() -> new UsernameNotFoundException("Invalid email or password"));
    }
}
