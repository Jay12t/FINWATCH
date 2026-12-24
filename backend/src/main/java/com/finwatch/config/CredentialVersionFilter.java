package com.finwatch.config;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
public class CredentialVersionFilter extends OncePerRequestFilter {
    private final JdbcIdentityRepository identityRepository;

    public CredentialVersionFilter(JdbcIdentityRepository identityRepository) {
        this.identityRepository = identityRepository;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof FinwatchUserPrincipal principal) {
            int currentVersion = identityRepository.findCredentialVersion(principal.userId()).orElse(-1);
            if (currentVersion != principal.credentialVersion()) {
                SecurityContextHolder.clearContext();
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
        }
        filterChain.doFilter(request, response);
    }
}
