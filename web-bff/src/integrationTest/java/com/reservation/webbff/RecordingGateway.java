package com.reservation.webbff;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;

/**
 * api-gateway'in yerine JDK'nın HTTP sunucusu: gelen her isteğin yöntemini, yolunu ve başlıklarını kaydeder, 200 ve boş
 * bir liste döner. Böylece web-bff'in gateway'e ne gönderdiği (token, dil) ve neyi hiç göndermediği (CSRF'siz POST) ayrı
 * ayrı görülür.
 */
final class RecordingGateway {

    record Received(String method, String path, Map<String, List<String>> headers) {

        @Nullable
        String header(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return values == null ? null : String.join(",", values);
        }
    }

    /** Güçlü ETag: booking'in rezervasyon sürümü gibi (ADR-0074). */
    static final String ETAG = "\"7\"";

    /** Tomcat 2 kB'tan küçük yanıtı zaten sıkıştırmaz: sıkıştırma kuralı ancak büyük gövdeyle denenir (ADR-0100). */
    private static final byte[] BODY =
            ("{\"items\":[],\"next\":null,\"padding\":\"" + "x".repeat(4096) + "\"}").getBytes(StandardCharsets.UTF_8);

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();

    private RecordingGateway(HttpServer server) {
        this.server = server;
    }

    static RecordingGateway start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            RecordingGateway gateway = new RecordingGateway(server);
            server.createContext("/", exchange -> {
                Map<String, List<String>> headers = new HashMap<>();
                exchange.getRequestHeaders()
                        .forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), List.copyOf(values)));
                gateway.received.add(new Received(
                        exchange.getRequestMethod(), exchange.getRequestURI().getPath(), Map.copyOf(headers)));
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.getResponseHeaders().add("ETag", ETAG);
                exchange.sendResponseHeaders(200, BODY.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(BODY);
                }
            });
            server.start();
            return gateway;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    List<Received> received() {
        return received;
    }

    void clear() {
        received.clear();
    }

    void stop() {
        server.stop(0);
    }
}
