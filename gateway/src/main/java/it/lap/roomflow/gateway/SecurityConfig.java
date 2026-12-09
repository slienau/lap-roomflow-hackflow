package it.lap.roomflow.gateway;

import jakarta.servlet.DispatcherType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The gateway as OAuth2 resource server (docs/services/keycloak.md, ADR 0007): reads are public, catalog writes
 * need the realm role {@code admin}, booking writes {@code user} or {@code admin}. {@code AUTH_ENABLED=false}
 * turns every check off, so a broken Keycloak setup can never block the required demo.
 */
@Configuration
class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, @Value("${roomflow.auth.enabled}") boolean authEnabled,
            ProblemDetailsAuthHandler problemHandler) {
        // A pure token API: no sessions, no cookies, so no CSRF protection is needed.
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable);

        if (!authEnabled) {
            log.warn("AUTH_ENABLED=false: the gateway checks no tokens, every request is allowed");
            http.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }

        log.info("AUTH_ENABLED=true: writes need a Keycloak token with the right realm role");
        http.authorizeHttpRequests(authorize -> authorize
                        // Spring's error page (e.g. a 404) must not turn into a 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // Reads are public, incl. /api/docs/** and /actuator/health: the dashboard needs no login.
                        .requestMatchers(HttpMethod.GET, "/**").permitAll()
                        .requestMatchers("/api/buildings/**", "/api/rooms/**").hasRole(Roles.ADMIN)
                        .requestMatchers("/api/bookings/**").hasAnyRole(Roles.USER, Roles.ADMIN)
                        // Any other write (no route exists for it) at least needs a valid token.
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(problemHandler)
                        .accessDeniedHandler(problemHandler)
                        // By default an unreachable Keycloak (AuthenticationServiceException) is rethrown and
                        // ends as 500; sending every failure to the handler turns it into 503.
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override
                            public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                                filter.setAuthenticationFailureHandler(problemHandler::commence);
                                return filter;
                            }
                        }))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problemHandler)
                        .accessDeniedHandler(problemHandler));
        return http.build();
    }

    private static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new KeycloakRealmRoleConverter());
        // Log lines and the security context show the user name, not Keycloak's internal user id.
        converter.setPrincipalClaimName("preferred_username");
        return converter;
    }

    /** Keycloak realm roles from keycloak/roomflow-realm.json. */
    static final class Roles {
        static final String ADMIN = "admin";
        static final String USER = "user";

        private Roles() {
        }
    }
}
