package com.suraj.groundly.upload.config;

import com.suraj.groundly.upload.common.constants.ApplicationConstants.Web;
import com.suraj.groundly.upload.common.properties.JwtSecurityProperties;
import com.suraj.groundly.upload.platform.security.ProblemSecurityHandlers;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfigurationSource;

/**
 * With {@code SECURITY_JWT_ENABLED=true} every API call needs a token from groundly-auth-service,
 * and the token's user owns the files they upload. Health, metrics and the API docs stay open.
 */
@Configuration
public class SecurityConfig {

    private static final String[] OPEN_PATHS = {
        Web.ACTUATOR_HEALTH_ROOT,
        Web.ACTUATOR_HEALTH,
        Web.ACTUATOR_INFO,
        Web.ACTUATOR_PROMETHEUS,
        Web.OPENAPI,
        Web.SWAGGER_UI,
        Web.SWAGGER_HTML,
        Web.ERROR
    };

    private static final String INVALID_TOKEN = "invalid_token";
    private static final String WRONG_AUDIENCE = "The token is not meant for this platform";

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtSecurityProperties properties,
            ProblemSecurityHandlers problemHandlers,
            CorsConfigurationSource corsConfigurationSource)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .exceptionHandling(
                        errors ->
                                errors.authenticationEntryPoint(problemHandlers.entryPoint())
                                        .accessDeniedHandler(problemHandlers.accessDeniedHandler()))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        if (properties.isEnabled()) {
            http.authorizeHttpRequests(
                            auth ->
                                    auth.requestMatchers(OPEN_PATHS)
                                            .permitAll()
                                            .anyRequest()
                                            .authenticated())
                    .oauth2ResourceServer(
                            oauth2 ->
                                    oauth2.jwt(Customizer.withDefaults())
                                            .authenticationEntryPoint(problemHandlers.entryPoint())
                                            .accessDeniedHandler(
                                                    problemHandlers.accessDeniedHandler()));
        } else {
            http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        }
        return http.build();
    }

    /** Keys are fetched on the first request and cached, so startup does not wait for auth. */
    @Bean
    @ConditionalOnProperty(prefix = "security.jwt", name = "enabled", havingValue = "true")
    JwtDecoder jwtDecoder(JwtSecurityProperties properties) {
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withJwkSetUri(properties.resolvedJwkSetUri()).build();
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(
                        JwtValidators.createDefaultWithIssuer(properties.getIssuerUri()),
                        audienceValidator(properties.getAudience())));
        return decoder;
    }

    /** Accepts only tokens issued for this platform. */
    static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            return audiences != null && audiences.contains(audience)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(
                            new OAuth2Error(INVALID_TOKEN, WRONG_AUDIENCE, null));
        };
    }
}
