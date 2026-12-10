package it.lap.roomflow.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Adapts every spec served at {@code /api/docs/{service}} for Swagger UI at the gateway (docs/api.md#openapi).
 * <p>
 * Server: sets the server of every spec served at {@code /api/docs/{service}} to {@code /api}, the gateway prefix
 * (docs/api.md#openapi). springdoc in the services fills in their internal address (e.g.
 * {@code http://booking-service:8080}), which a browser cannot reach, so Swagger UI's "Try it out" would fail.
 * A relative URL resolves against the address the spec was loaded from, so it works for any host the gateway
 * is reached by.
 * <p>
 * Token: adds an optional bearer scheme, so Swagger UI shows <em>Authorize</em> and sends a Keycloak token
 * (docs/services/keycloak.md). Optional ({@code security: [{}, {bearer: []}]}), because reads need no token.
 */
@Component
class OpenApiSpecFilter extends OncePerRequestFilter {

    static final String SERVER_URL = "/api";

    private static final Logger log = LoggerFactory.getLogger(OpenApiSpecFilter.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/docs/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ContentCachingResponseWrapper cached = new ContentCachingResponseWrapper(response);
        chain.doFilter(request, cached);
        if (cached.getStatus() == HttpServletResponse.SC_OK) {
            rewriteServers(cached);
        }
        cached.copyBodyToResponse();
    }

    private static void rewriteServers(ContentCachingResponseWrapper cached) throws IOException {
        JsonNode spec;
        try {
            spec = JSON.readTree(cached.getContentAsByteArray());
        } catch (JacksonException e) {
            log.warn("Spec is not JSON, left unchanged: {}", e.getOriginalMessage());
            return;
        }
        if (!(spec instanceof ObjectNode object) || !object.has("openapi")) {
            return;
        }
        object.putArray("servers").addObject()
                .put("url", SERVER_URL)
                .put("description", "RoomFlow gateway");
        ObjectNode components = object.has("components") && object.get("components") instanceof ObjectNode c
                ? c : object.putObject("components");
        ObjectNode schemes = components.get("securitySchemes") instanceof ObjectNode s
                ? s : components.putObject("securitySchemes");
        schemes.putObject("bearer")
                .put("type", "http")
                .put("scheme", "bearer")
                .put("bearerFormat", "JWT")
                .put("description", "Keycloak access token; writes need it when AUTH_ENABLED=true");
        var security = object.putArray("security");
        security.addObject();
        security.addObject().putArray("bearer");
        cached.resetBuffer();
        cached.getOutputStream().write(JSON.writeValueAsBytes(object));
    }
}
