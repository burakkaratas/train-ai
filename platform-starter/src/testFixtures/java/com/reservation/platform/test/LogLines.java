package com.reservation.platform.test;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.system.CapturedOutput;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Yakalanan konsol çıktısının JSON satırları (ADR-0018). Testler log satırını metin olarak değil, alanlarıyla denetler:
 * log aracı da satırı böyle okur.
 */
public final class LogLines {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private LogLines() {}

    /** Çıktıdaki her JSON satırı, sırayla. JSON olmayan satır (ör. JVM'in kendi uyarısı) atlanır. */
    public static List<JsonNode> of(CapturedOutput output) {
        return output.getOut()
                .lines()
                .filter(line -> line.startsWith("{"))
                .map(JSON::readTree)
                .toList();
    }

    /** Belirtilen logger'ın yazdığı satırlar. */
    public static List<JsonNode> from(CapturedOutput output, Class<?> logger) {
        return of(output).stream()
                .filter(line -> logger.getName().equals(text(line, "log.logger")))
                .toList();
    }

    /**
     * Belirtilen logger'ın satırları, en az biri gelene dek (en çok 2 saniye) bekleyerek. İstek bitince yazılan satır
     * (erişim logu) istemci yanıtı aldıktan birkaç milisaniye sonra çıkabilir: 401'i güvenlik zinciri yazıp hemen
     * gönderir, filtre zinciri ondan sonra çözülür.
     */
    public static List<JsonNode> awaitFrom(CapturedOutput output, Class<?> logger) {
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        List<JsonNode> lines = from(output, logger);
        while (lines.isEmpty() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            lines = from(output, logger);
        }
        return lines;
    }

    /**
     * Alanın değeri; yoksa {@code null}. ECS iki yazımı da kabul eder ve Spring Boot ikisini de üretir:
     * {@code "trace.id":"..."} (noktalı anahtar) ve {@code "user":{"id":"..."}} (iç içe nesne). Log aracı (Elasticsearch,
     * Loki) ikisini aynı alan olarak okur; test de öyle okur.
     */
    public static @Nullable String text(JsonNode line, String field) {
        JsonNode dotted = line.get(field);
        JsonNode node = dotted != null ? dotted : line.at("/" + field.replace('.', '/'));
        return node.isMissingNode() || node.isNull() ? null : node.asString();
    }
}
