package com.reservation.e2e;

import java.net.URI;
import org.jspecify.annotations.Nullable;

/**
 * Testlerin hedefi (ADR-0093): sistem özellikleri, Gradle'da {@code -Pe2e.xxx=...}. Varsayılanlar compose'un adresleri;
 * kind'da gateway Envoy'un 8080'i, Keycloak aynı. {@code e2e.mailpitUrl} boşsa e-posta denetimi atlanır (kind: Mailpit
 * yok).
 *
 * @param baseUrl gateway
 * @param tokenUrl Keycloak'ın token ucu
 * @param mailpitUrl Mailpit'in API'si; yoksa {@code null}
 */
record E2eSettings(URI baseUrl, URI tokenUrl, @Nullable URI mailpitUrl) {

    static final String DEFAULT_BASE_URL = "http://localhost:8080";
    static final String DEFAULT_TOKEN_URL = "http://localhost:8180/realms/reservation/protocol/openid-connect/token";
    static final String DEFAULT_MAILPIT_URL = "http://localhost:8025";

    static E2eSettings fromSystemProperties() {
        String mailpit = System.getProperty("e2e.mailpitUrl", DEFAULT_MAILPIT_URL);
        return new E2eSettings(
                URI.create(System.getProperty("e2e.baseUrl", DEFAULT_BASE_URL)),
                URI.create(System.getProperty("e2e.tokenUrl", DEFAULT_TOKEN_URL)),
                mailpit.isBlank() ? null : URI.create(mailpit));
    }
}
