package com.reservation.platform.clickhouse;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Bir göç dosyası (ADR-0080): {@code V<sürüm>__<açıklama>.sql}, içeriğin özeti ve ifadeleri.
 *
 * <p>Kurallar:
 *
 * <ul>
 *   <li>Her ifade satır sonundaki {@code ;} ile biter; yalnızca {@code --} ile başlayan satırlar yorumdur.
 *   <li>Özet (SHA-256) satır sonları LF'ye çevrilmiş içerikten: Windows'taki checkout özeti değiştirmez.
 *   <li>Her ifade yeniden koşulabilir: ClickHouse'ta DDL işlemsel değil, yarıda kalan göç baştan koşar. {@code CREATE}
 *       {@code IF NOT EXISTS} ya da {@code OR REPLACE}, {@code DROP} {@code IF EXISTS}, {@code ALTER}'ın
 *       {@code ADD}/{@code DROP COLUMN} (ve {@code INDEX}, {@code PROJECTION}, {@code CONSTRAINT}) kısmı
 *       {@code IF [NOT] EXISTS} ister; {@code RENAME}, {@code EXCHANGE} ve {@code INSERT} reddedilir.
 * </ul>
 *
 * @param version sürüm (1'den başlar)
 * @param description açıklama (dosya adından, {@code _} boşluk olur)
 * @param file dosyanın adı
 * @param checksum içeriğin SHA-256 özeti (onaltılık)
 * @param statements ifadeler, sırayla
 */
public record ClickHouseMigration(
        int version, String description, String file, String checksum, List<String> statements) {

    static final Pattern NAME = Pattern.compile("V([1-9]\\d*)__(\\w+)\\.sql");

    private static final Pattern END_OF_STATEMENT = Pattern.compile(";[ \\t]*(?:\\n|$)");
    private static final Pattern SPACE = Pattern.compile(" ");
    private static final Pattern WORD = Pattern.compile("[A-Z]++");
    private static final List<String> IF_NOT_EXISTS = List.of("IF", "NOT", "EXISTS");
    private static final List<String> IF_EXISTS = List.of("IF", "EXISTS");
    private static final Pattern ALTER_WITHOUT_CONDITION =
            Pattern.compile("\\b(ADD|DROP) (COLUMN|INDEX|PROJECTION|CONSTRAINT|STATISTICS) (?!IF )");
    private static final List<String> NOT_RERUNNABLE = List.of("RENAME ", "EXCHANGE ", "INSERT ");

    public ClickHouseMigration {
        statements = List.copyOf(statements);
    }

    /**
     * Dosyayı okur ve kurallara göre denetler.
     *
     * @throws SystemException {@code PLT-SYS-0006}: ad ya da ifade kurala uymuyor
     */
    static ClickHouseMigration parse(String file, String content) {
        Matcher name = NAME.matcher(file);
        if (!name.matches()) {
            throw invalid(file, "name is not V<version>__<description>.sql");
        }
        String normalized = content.replace("\r\n", "\n");
        List<String> statements = statements(normalized);
        if (statements.isEmpty()) {
            throw invalid(file, "no statement");
        }
        statements.forEach(statement -> requireRerunnable(file, statement));
        return new ClickHouseMigration(
                Integer.parseInt(name.group(1)), name.group(2).replace('_', ' '), file, sha256(normalized), statements);
    }

    private static List<String> statements(String content) {
        String withoutComments =
                content.lines().filter(line -> !line.strip().startsWith("--")).collect(Collectors.joining("\n"));
        return END_OF_STATEMENT
                .splitAsStream(withoutComments)
                .filter(part -> !part.isBlank())
                .map(String::strip)
                .toList();
    }

    private static void requireRerunnable(String file, String statement) {
        String normalized = statement.replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        boolean rerunnable = switch (normalized.substring(0, normalized.indexOf(' ') + 1)) {
            case "CREATE " -> normalized.startsWith("CREATE OR REPLACE ") || guarded(normalized, IF_NOT_EXISTS);
            case "DROP " -> guarded(normalized, IF_EXISTS);
            case "ALTER " -> !ALTER_WITHOUT_CONDITION.matcher(normalized).find();
            default -> NOT_RERUNNABLE.stream().noneMatch(normalized::startsWith);
        };
        if (!rerunnable) {
            throw invalid(file, "statement cannot run again: " + firstLine(statement));
        }
    }

    /**
     * {@code CREATE <tür> IF NOT EXISTS ...}, {@code DROP <tür> IF EXISTS ...}: ilk sözcükle koşul arasında yalnızca
     * nesnenin türü, bir ya da birkaç sözcük ({@code TABLE}, {@code MATERIALIZED VIEW}). Düzenli ifade yerine sözcükler:
     * {@code [A-Z ]+? IF} geri izlerdi (Sonar S8786).
     */
    private static boolean guarded(String statement, List<String> guard) {
        List<String> words = SPACE.splitAsStream(statement).toList();
        int at = Collections.indexOfSubList(words, guard);
        return at > 1
                && words.subList(1, at).stream()
                        .allMatch(word -> WORD.matcher(word).matches());
    }

    private static String firstLine(String statement) {
        return statement.lines().findFirst().orElse(statement);
    }

    private static String sha256(String content) {
        try {
            return java.util.HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, impossible);
        }
    }

    static SystemException invalid(String file, String reason) {
        return new SystemException(PlatformErrorCodes.CLICKHOUSE_MIGRATION_INVALID, null, file, reason);
    }
}
