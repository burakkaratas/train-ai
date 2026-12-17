package com.reservation.platform.test;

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
