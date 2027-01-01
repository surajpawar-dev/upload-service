package com.suraj.groundly.upload.common.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Checking the tokens that groundly-auth-service signs. */
@Getter
@Setter
@ConfigurationProperties(prefix = "security.jwt")
public class JwtSecurityProperties {

    /** When false every request is allowed, as before login existed. */
    private boolean enabled;

    /** Expected {@code iss} claim; the same value as {@code AUTH_ISSUER} on the auth service. */
    private String issuerUri = "http://localhost:8084";

    /** Where the public keys are. Defaults to {@code <issuer-uri>/.well-known/jwks.json}. */
    private String jwkSetUri;

    /** Expected {@code aud} claim. */
    private String audience = "groundly";

    public String resolvedJwkSetUri() {
        if (jwkSetUri != null && !jwkSetUri.isBlank()) {
            return jwkSetUri;
        }
        return stripTrailingSlashes(issuerUri) + WELL_KNOWN_JWKS;
    }

    private static final String WELL_KNOWN_JWKS = "/.well-known/jwks.json";

    private static String stripTrailingSlashes(String uri) {
        int end = uri.length();
        while (end > 0 && uri.charAt(end - 1) == '/') {
            end--;
        }
        return uri.substring(0, end);
    }
}
