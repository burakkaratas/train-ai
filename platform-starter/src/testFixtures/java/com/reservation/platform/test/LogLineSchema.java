package com.reservation.platform.test;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.reservation.platform.logging.SensitiveKeysJsonMembersCustomizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Loglama standardının makine tarafı (ADR-0060): bir satır şemaya uyuyor mu, yasak anahtar ya da yasak değer kalıbı
 * taşıyor mu. Her servisin {@code StructuredLoggingIT}'i yakaladığı her satırı buradan geçirir.
 *
 * <ul>
 *   <li><b>Şema</b> ({@code logging/log-line.schema.json}, JSON Schema 2020-12): zorunlu alanlar, seviye kümesi,
 *       {@code trace.id}, {@code user.id}, {@code errorCode}, {@code event.*} biçimleri; ERROR satırı exception taşır.
 *   <li><b>Yasak anahtarlar:</b> biçimleyicinin maskelediği adların aynısı ({@link SensitiveKeysJsonMembersCustomizer}):
 *       maskelenmiş olsa bile anahtarın satırda olması standardın ihlalidir, build kırılır.
 *   <li><b>Yasak değerler:</b> kart numarası, IBAN, e-posta, {@code Bearer} token; mesaj metni dahil satırın tamamında.
 * </ul>
 */
public final class LogLineSchema {

    private static final Schema SCHEMA = load();

    private static final Map<String, Pattern> FORBIDDEN_VALUES = Map.of(
            "kart numarası", Pattern.compile("\\b(?:4[0-9]{3}|5[1-5][0-9]{2})(?:[ -]?[0-9]{4}){3}\\b"),
            "IBAN", Pattern.compile("\\bTR[0-9]{2}(?: ?[0-9]{4}){5} ?[0-9]{2}\\b"),
            "e-posta", Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
            "Bearer token", Pattern.compile("Bearer [A-Za-z0-9._~+/=-]{20,}"));

    /**
     * UUID, kalıplara bakılmadan satırdan çıkarılır: yalnızca rakamlardan oluşan parçaları kart numarasına benzeyebilir
     * ({@code 46689155-9762-4915-bea4-...}, Kafka'nın rastgele üye kimliği).
     */
    private static final Pattern UUID =
            Pattern.compile("\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");

    /**
     * {@code span.id} 16 rastgele onaltılık hane; hepsi rakam çıkınca kart numarasına benzeyebilir
     * ({@code 5365667946550652}). Yalnızca bu alan çıkarılır: mesajdaki ya da başka alandaki 16 rakam yine bulunur.
     */
    private static final Pattern SPAN_ID = Pattern.compile("(\"span\":\\{\"id\"|\"span\\.id\"):\"[0-9a-f]{16}\"");

    private LogLineSchema() {}

    /** Şema ihlalleri, okunur metin olarak; boşsa satır geçerli. */
    public static List<String> violations(JsonNode line) {
        return SCHEMA.validate(line).stream().map(Error::toString).toList();
    }

    /** Satırın herhangi bir derinliğindeki yasak anahtarlar (noktalı yol olarak). */
    public static List<String> sensitiveKeys(JsonNode line) {
        List<String> found = new ArrayList<>();
        collect(line, "", found);
        return found;
    }

    /** Satırın metninde geçen yasak değer kalıplarının adları. */
    public static List<String> sensitiveValues(String line) {
        String text =
                UUID.matcher(SPAN_ID.matcher(line).replaceAll("$1:\"span\"")).replaceAll("uuid");
        return FORBIDDEN_VALUES.entrySet().stream()
                .filter(entry -> entry.getValue().matcher(text).find())
                .map(Map.Entry::getKey)
                .toList();
    }

    private static void collect(JsonNode node, String prefix, List<String> found) {
        if (!node.isObject()) {
            return;
        }
        node.properties().forEach(entry -> {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            if (SensitiveKeysJsonMembersCustomizer.isSensitiveName(entry.getKey())) {
                found.add(path);
            }
            collect(entry.getValue(), path, found);
        });
    }

    private static Schema load() {
        try (InputStream schema = Objects.requireNonNull(
                LogLineSchema.class.getResourceAsStream("/logging/log-line.schema.json"), "log-line.schema.json")) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(schema);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
