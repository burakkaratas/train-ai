package com.reservation.e2e;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Sisteme giden tek kapı: gateway (ADR-0077) ve Keycloak'ın token ucu. JDK'nın {@link HttpClient}'ı; her istek
 * {@code Accept-Language: tr} taşır (hata mesajları ve e-postalar Türkçe).
 */
final class Gateway {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private final E2eSettings settings;

    Gateway(E2eSettings settings) {
        this.settings = settings;
    }

    E2eSettings settings() {
        return settings;
    }

    Response get(String path, String token) {
        return send("GET", path, token, null, Map.of());
    }

    Response post(String path, String token, @Nullable String body) {
        return send("POST", path, token, body, Map.of());
    }

    Response post(String path, String token, @Nullable String body, Map<String, String> headers) {
        return send("POST", path, token, body, headers);
    }

    Response delete(String path, String token) {
        return send("DELETE", path, token, null, Map.of());
    }

    /**
     * Test kullanıcısının erişim belirteci (realm'in geliştirici istemcisi, parola akışı; ADR-0013). Belirteç beş dakika
     * yaşar: her test kendi belirtecini alır.
     */
    String token(String username) {
        String form = Map.of(
                        "grant_type", "password",
                        "client_id", "reservation-dev-cli",
                        "username", username,
                        "password", "test")
                .entrySet()
                .stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .reduce((a, b) -> a + "&" + b)
                .orElseThrow();
        HttpRequest request = HttpRequest.newBuilder(settings.tokenUrl())
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        return exchange("token " + username, request).expect(200).text("access_token");
    }

    /** Gateway'in dışında bir JSON GET (Mailpit). */
    Response getJson(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("Accept", "application/json")
                .GET()
                .build();
        return exchange("GET " + uri, request);
    }

    private Response send(
            String method, String path, String token, @Nullable String body, Map<String, String> headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(settings.baseUrl().resolve(path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .header("Accept-Language", "tr")
                .method(
                        method,
                        body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        headers.forEach(builder::header);
        return exchange(method + " " + path, builder.build());
    }

    private Response exchange(String name, HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(name, response.statusCode(), parse(response.body()), response.headers());
        } catch (IOException e) {
            throw new AssertionError(name + ": istek gönderilemedi (sistem açık mı? " + settings + ")", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(name + ": kesildi", e);
        }
    }

    private JsonNode parse(String body) {
        if (body.isBlank()) {
            return JsonNodeFactory.instance.objectNode();
        }
        try {
            return json.readTree(body);
        } catch (RuntimeException e) {
            return JsonNodeFactory.instance.objectNode().put("raw", body);
        }
    }
}
