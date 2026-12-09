package it.lap.roomflow.gateway;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Plays Keycloak for the gateway tests without Docker: serves the realm's public signing key at the same path as
 * Keycloak ({@code /realms/roomflow/protocol/openid-connect/certs}) and signs tokens shaped like Keycloak's, with
 * realm roles in {@code realm_access.roles}. Tokens signed by {@link #foreignToken} use a key the gateway never sees.
 */
final class FakeKeycloak {

    /** What the gateway expects as {@code iss}; set as KEYCLOAK_PUBLIC_URL in the tests. */
    static final String PUBLIC_URL = "http://localhost:8180";
    static final String ISSUER = PUBLIC_URL + "/realms/roomflow";

    private final RSAKey signingKey = generateKey("roomflow-test-key");
    private final RSAKey foreignKey = generateKey("roomflow-test-key");
    private final HttpServer server;

    FakeKeycloak() {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        server.createContext("/realms/roomflow/protocol/openid-connect/certs", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            exchange.getResponseBody().write(jwks);
            exchange.close();
        });
        server.start();
    }

    /** Internal address, set as KEYCLOAK_URL in the tests. */
    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    void stop() {
        server.stop(0);
    }

    /** A valid token for {@code username} with these realm roles, as Keycloak would issue it. */
    String token(String username, String... roles) {
        return sign(signingKey, claims(username, ISSUER, Instant.now().plus(Duration.ofMinutes(5)), roles));
    }

    String expiredToken(String username, String... roles) {
        return sign(signingKey, claims(username, ISSUER, Instant.now().minus(Duration.ofMinutes(5)), roles));
    }

    String tokenWithIssuer(String issuer, String username, String... roles) {
        return sign(signingKey, claims(username, issuer, Instant.now().plus(Duration.ofMinutes(5)), roles));
    }

    /** Same shape and key id, but signed with a key that is not in the JWK set. */
    String foreignToken(String username, String... roles) {
        return sign(foreignKey, claims(username, ISSUER, Instant.now().plus(Duration.ofMinutes(5)), roles));
    }

    private static JWTClaimsSet claims(String username, String issuer, Instant expiresAt, String... roles) {
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject("user-id-of-" + username)
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .issueTime(Date.from(expiresAt.minus(Duration.ofMinutes(30))))
                .expirationTime(Date.from(expiresAt))
                .build();
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                    claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey generateKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
