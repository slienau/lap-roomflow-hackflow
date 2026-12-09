package it.lap.roomflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class KeycloakRealmRoleConverterTest {

    private final KeycloakRealmRoleConverter converter = new KeycloakRealmRoleConverter();

    @Test
    void mapsRealmRolesToSpringRoles() {
        Jwt jwt = jwt(Map.of("realm_access", Map.of("roles", List.of("admin", "user", "offline_access"))));

        assertThat(authorities(jwt)).containsExactly("ROLE_admin", "ROLE_user", "ROLE_offline_access");
    }

    @Test
    void ignoresClientRoles() {
        // Keycloak puts client roles under resource_access; only realm roles count (docs/services/keycloak.md).
        Jwt jwt = jwt(Map.of(
                "realm_access", Map.of("roles", List.of("user")),
                "resource_access", Map.of("roomflow-cli", Map.of("roles", List.of("admin")))));

        assertThat(authorities(jwt)).containsExactly("ROLE_user");
    }

    @Test
    void tokenWithoutRealmRolesHasNoRoles() {
        assertThat(authorities(jwt(Map.of("scope", "openid")))).isEmpty();
        assertThat(authorities(jwt(Map.of("realm_access", Map.of())))).isEmpty();
        assertThat(authorities(jwt(Map.of("realm_access", "not-an-object")))).isEmpty();
    }

    private List<String> authorities(Jwt jwt) {
        return converter.convert(jwt).stream().map(GrantedAuthority::getAuthority).toList();
    }

    private static Jwt jwt(Map<String, Object> claims) {
        return Jwt.withTokenValue("token").header("alg", "RS256").subject("someone").claims(c -> c.putAll(claims))
                .build();
    }
}
