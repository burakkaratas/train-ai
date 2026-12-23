package com.reservation.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;

/**
 * Gateway'in arkasındaki servisin yerine JDK'nın HTTP sunucusu: gelen her isteğin yolunu ve başlıklarını kaydeder.
 * Yolu {@code /fail} ile biten istek 500, {@code /conflict} ile biten 409 alır, gerisi 200 ve boş bir sayfa.
 */
final class RecordingBackend {

    /** Servisin gördüğü istek: yol ve başlıklar (ad küçük harfle). */
    record Received(String path, Map<String, List<String>> headers) {

        @Nullable
        String header(String name) {
            List<String> values = headers.get(name.toLowerCase(java.util.Locale.ROOT));
            return values == null ? null : String.join(",", values);
        }
    }

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();

    private RecordingBackend(HttpServer server) {
        this.server = server;
    }

    static RecordingBackend start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            RecordingBackend backend = new RecordingBackend(server);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                Map<String, List<String>> headers = new java.util.HashMap<>();
                exchange.getRequestHeaders()
                        .forEach((name, values) ->
                                headers.put(name.toLowerCase(java.util.Locale.ROOT), List.copyOf(values)));
                backend.received.add(new Received(path, Map.copyOf(headers)));
                int status = 200;
                String json = "{\"items\":[],\"next\":null}";
                if (path.endsWith("/fail")) {
                    status = 500;
                    json = "{\"status\":500,\"errorCode\":\"PLT-SYS-0001\"}";
                } else if (path.endsWith("/conflict")) {
                    status = 409;
                    json = "{\"status\":409,\"errorCode\":\"INV-BUS-0004\"}";
                }
                byte[] body = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return backend;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    List<Received> received() {
        return List.copyOf(received);
    }

    long count(String path) {
        return received.stream().filter(request -> request.path().equals(path)).count();
    }

    void clear() {
        received.clear();
    }

    void stop() {
        server.stop(0);
    }
}
