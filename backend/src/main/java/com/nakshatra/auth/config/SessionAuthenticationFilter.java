package com.nakshatra.auth.config;

import com.nakshatra.auth.dto.LoginResponse;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.web.filter.OncePerRequestFilter;

/** Spring Session persists only the account ID and version. Authorization is current on every request. */
public final class SessionAuthenticationFilter extends OncePerRequestFilter {
    private static final String PRINCIPAL = FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME;
    private static final String VERSION = "sessionVersion";
    private final UserRepository users;

    SessionAuthenticationFilter(UserRepository users) {
        this.users = users;
    }

    public static void start(HttpServletRequest request, LoginResponse login) {
        var previous = request.getSession(false);
        if (previous != null) previous.invalidate();
        var session = request.getSession(true);
        session.setAttribute(PRINCIPAL, login.userId().toString());
        session.setAttribute(VERSION, login.sessionVersion());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        var session = request.getSession(false);
        if (session != null) {
            // Enforce absolute expiry as well as JDBC's sliding inactivity timeout.
            if (session.getAttribute(PRINCIPAL) instanceof String id
                    && session.getAttribute(VERSION) instanceof Long version
                    && Instant.ofEpochMilli(session.getCreationTime()).plus(Duration.ofDays(7)).isAfter(Instant.now())) {
                var account = users.findByIdAndSessionVersion(UUID.fromString(id), version)
                        .filter(user -> user.getStatus() == UserStatus.ACTIVE && user.getEmailVerifiedAt() != null)
                        .filter(user -> !user.getRoles().isEmpty());
                if (account.isPresent()) {
                    var login = LoginResponse.from(account.get(), null);
                    var authorities = login.roles().stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList();
                    var auth = UsernamePasswordAuthenticationToken.authenticated(login.userId(), null, authorities);
                    SecurityContextHolder.getContext().setAuthentication(auth);
                    request.setAttribute(LoginResponse.class.getName(), login);
                } else {
                    session.invalidate();
                }
            } else {
                session.invalidate();
            }
        }
        chain.doFilter(request, response);
    }
}
