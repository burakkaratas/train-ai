package com.reservation.architecture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Göçlerde, dolu olabilecek bir tabloya kilitleyerek indeks kuran ifadeleri arar (ADR-0052). {@code CREATE INDEX}
 * tabloya yazmayı indeks bitene kadar durdurur; büyük bir tabloda bu dakikalar sürer. Var olan bir tabloya indeks
 * {@code CREATE INDEX CONCURRENTLY} ile kurulur, tekil kısıt da önce böyle kurulan indeksle
 * ({@code ADD CONSTRAINT ... UNIQUE USING INDEX}).
 *
 * <p>Aynı dosyada açılan tablo boştur; ona düz {@code CREATE INDEX} serbesttir. Bulunanlar:
 *
 * <ul>
 *   <li>{@code CONCURRENTLY}'siz {@code CREATE [UNIQUE] INDEX ... ON t}, {@code t} dosyada açılmamışsa;
 *   <li>{@code ALTER TABLE t ... ADD [CONSTRAINT c] UNIQUE | PRIMARY KEY | EXCLUDE} ({@code USING INDEX}'siz), aynı
 *       koşulla.
 * </ul>
 *
 * <p>Dosyalar servisin sınıf yolundaki {@code db/migration} klasöründen okunur; yorumlar ({@code --}) sayılmaz. Kural
 * gelmeden yazılmış dört göç {@link #BEFORE_THE_RULE}'da: Flyway uygulanmış bir göçün değişmesine izin vermez (sağlama
 * toplamı), liste büyümez.
 */
final class MigrationIndexes {

    /**
     * Kuraldan önce yazılmış, düz {@code CREATE INDEX}'li göçler (inventory ve payment). Tabloları o gün küçüktü;
     * değiştirilemezler.
     */
    private static final Set<String> BEFORE_THE_RULE =
            Set.of("V4__seat_hold.sql", "V7__range_hold.sql", "V10__sale.sql", "V2__payment_queries.sql");

    private static final Pattern COMMENT = Pattern.compile("--[^\n]*");
    private static final Pattern STATEMENT_END = Pattern.compile(";");
    private static final Pattern CREATED_TABLE =
            Pattern.compile("create\\s+(?:unlogged\\s+)?table\\s+(?:if\\s+not\\s+exists\\s+)?([\\w.\"%]+)");
    private static final Pattern CREATE_INDEX = Pattern.compile(
            "create\\s+(?:unique\\s+)?index\\s+(concurrently\\s+)?(?:if\\s+not\\s+exists\\s+)?(?:[\\w\"]+\\s+)?on\\s+"
                    + "(?:only\\s+)?([\\w.\"]+)");
    private static final Pattern ALTER_TABLE =
            Pattern.compile("^alter\\s+table\\s+(?:if\\s+exists\\s+)?(?:only\\s+)?([\\w.\"]+)");
    private static final Pattern ADD_INDEXED_CONSTRAINT = Pattern.compile(
            "add\\s+(?:constraint\\s+[\\w\"]+\\s+)?(?:unique(?:\\s+nulls\\s+(?:not\\s+)?distinct)?|primary\\s+key"
                    + "|exclude)(?!\\s+using\\s+index)\\b");

    private MigrationIndexes() {}

    /** Kilitleyerek indeks kuran ifadeler, {@code dosya: ifade} biçiminde; yoksa boş. */
    static List<String> find(ClassLoader classLoader) {
        List<String> found = new ArrayList<>();
        for (Path file : files(classLoader)) {
            if (!BEFORE_THE_RULE.contains(file.getFileName().toString())) {
                found.addAll(lockingIndexesIn(file.getFileName().toString(), read(file)));
            }
        }
        return found;
    }

    /** Bir göçün metnindeki kilitleyen indeks ifadeleri; {@link #find} her dosya için bunu çağırır. */
    static List<String> lockingIndexesIn(String fileName, String sql) {
        String text = COMMENT.matcher(sql).replaceAll("").toLowerCase(Locale.ROOT);
        Set<String> created = new HashSet<>();
        Matcher table = CREATED_TABLE.matcher(text);
        while (table.find()) {
            created.add(bare(table.group(1)));
        }
        List<String> found = new ArrayList<>();
        Matcher index = CREATE_INDEX.matcher(text);
        while (index.find()) {
            if (index.group(1) == null && !created.contains(bare(index.group(2)))) {
                found.add(fileName + ": " + oneLine(index.group()));
            }
        }
        for (String statement : STATEMENT_END.split(text, -1)) {
            String trimmed = statement.strip();
            Matcher alter = ALTER_TABLE.matcher(trimmed);
            if (alter.find() && !created.contains(bare(alter.group(1)))) {
                Matcher constraint = ADD_INDEXED_CONSTRAINT.matcher(trimmed);
                while (constraint.find()) {
                    found.add(fileName + ": alter table " + bare(alter.group(1)) + " " + oneLine(constraint.group()));
                }
            }
        }
        return found;
    }

    /** Şema öneki ve tırnaksız tablo adı: {@code inventory."event"} ile {@code event} aynı tablo. */
    private static String bare(String name) {
        String unquoted = name.replace("\"", "");
        return unquoted.substring(unquoted.lastIndexOf('.') + 1);
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\s+", " ");
    }

    private static List<Path> files(ClassLoader classLoader) {
        List<Path> files = new ArrayList<>();
        try {
            for (URL url : Collections.list(classLoader.getResources("db/migration"))) {
                if ("file".equals(url.getProtocol())) {
                    try (Stream<Path> entries = Files.list(Path.of(url.toURI()))) {
                        entries.filter(entry -> entry.getFileName().toString().endsWith(".sql"))
                                .sorted()
                                .forEach(files::add);
                    }
                }
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        } catch (URISyntaxException exception) {
            throw new IllegalStateException(exception);
        }
        return files;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
