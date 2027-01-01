package com.suraj.groundly.upload.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class CurrentUserTest {

    private final CurrentUser currentUser = new CurrentUser();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theTokenSubjectIsTheUser() {
        Jwt jwt =
                Jwt.withTokenValue("t")
                        .header("alg", "RS256")
                        .subject("user-7")
                        .issuedAt(Instant.now())
                        .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertThat(currentUser.id()).contains("user-7");
    }

    @Test
    void thereIsNoUserWithoutAToken() {
        assertThat(currentUser.id()).isEmpty();
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("someone", "x"));
        assertThat(currentUser.id()).isEmpty();
    }

    @Test
    void aSignedInPersonIsLimitedAndTheirTokenIsKept() {
        signIn(List.of("USER"));

        assertThat(currentUser.isLimited()).isTrue();
        assertThat(currentUser.personToken()).contains("person-token");
    }

    @Test
    void adminsAndServicesAreNotLimited() {
        signIn(List.of("USER", "ADMIN"));
        assertThat(currentUser.isLimited()).isFalse();
        assertThat(currentUser.personToken()).isEmpty();

        signIn(List.of("SERVICE"));
        assertThat(currentUser.isLimited()).isFalse();
    }

    @Test
    void aTokenWithoutRolesIsLimitedAndNoTokenIsNot() {
        assertThat(currentUser.isLimited()).isFalse();
        assertThat(currentUser.personToken()).isEmpty();

        signIn(null);
        assertThat(currentUser.isLimited()).isTrue();
    }

    private static void signIn(List<String> roles) {
        Jwt.Builder builder =
                Jwt.withTokenValue("person-token")
                        .header("alg", "RS256")
                        .subject("user-7")
                        .issuedAt(Instant.now());
        if (roles != null) {
            builder.claim(CurrentUser.ROLES_CLAIM, roles);
        }
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(builder.build()));
    }
}
