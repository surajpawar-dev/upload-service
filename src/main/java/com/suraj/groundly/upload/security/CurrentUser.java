package com.suraj.groundly.upload.security;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** The signed-in person, taken from the request's token. Empty when sign-in is turned off. */
@Component
public class CurrentUser {

    static final String ROLES_CLAIM = "roles";
    private static final Set<String> UNLIMITED_ROLES = Set.of("ADMIN", "SERVICE");

    /** Whether usage limits apply: a signed-in person who is not an admin or a service. */
    public boolean isLimited() {
        return token().filter(token -> !unlimited(token)).isPresent();
    }

    /** The signed-in person's own token, when usage limits apply to them. */
    public Optional<String> personToken() {
        return token().filter(token -> !unlimited(token))
                .map(token -> token.getToken().getTokenValue());
    }

    private static Optional<JwtAuthenticationToken> token() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof JwtAuthenticationToken token
                ? Optional.of(token)
                : Optional.empty();
    }

    private static boolean unlimited(JwtAuthenticationToken token) {
        List<String> roles = token.getToken().getClaimAsStringList(ROLES_CLAIM);
        return roles != null && roles.stream().anyMatch(UNLIMITED_ROLES::contains);
    }

    public Optional<String> id() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken token) {
            return Optional.ofNullable(token.getToken().getSubject());
        }
        return Optional.empty();
    }
}
