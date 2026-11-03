package com.mockwallet.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Arrays;
import java.util.List;

/**
 * app.cors.allowed-origins (env ALLOWED_ORIGINS), comma separated, e.g.
 * "http://localhost:5173,https://admin.example.com". Empty = no cross-origin access.
 * "*" is refused at startup: a wallet API should only be reachable from its own frontends.
 */
@ConfigurationProperties(prefix = "app.cors")
public record CorsProperties(String allowedOrigins) {

    public CorsProperties {
        for (String origin : split(allowedOrigins)) {
            if (origin.contains("*")) {
                throw new IllegalStateException("app.cors.allowed-origins must list explicit origins, '*' is not allowed");
            }
            if (!origin.matches("^https?://[^/\\s]+$")) {
                throw new IllegalStateException("Invalid origin '" + origin + "': expected scheme://host[:port] without a path");
            }
        }
    }

    public List<String> origins() {
        return split(allowedOrigins);
    }

    private static List<String> split(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
