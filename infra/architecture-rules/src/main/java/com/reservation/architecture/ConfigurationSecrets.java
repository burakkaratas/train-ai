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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Servisin yapılandırma dosyalarında yazılı sır arar (ADR-0045): {@code application.yaml} ve her
 * {@code application-<profil>.yaml} (ya da {@code .yml}, {@code .properties}). Sır ortamdan gelir: ortam değişkeni ya
 * da bağlanan dosya ({@code /run/secrets}). Yapılandırmada yalnızca onu gösteren bir yer tutucu durabilir
 * ({@code password: ${DB_PASSWORD}}).
 *
 * <p>Anahtarın son parçası {@code password}, {@code secret}, {@code credentials}, {@code private-key} ya da
 * {@code api-key} içeriyor ve değeri {@code ${...}} değilse satır sır sayılır. Yorum satırları ({@code #})
 * sayılmaz. Dosyalar servisin sınıf yolundaki {@code application.*}'in yanındaki klasörden okunur; jar'ın içindekiler
 * (kütüphaneler) taranmaz.
 */
final class ConfigurationSecrets {

    private static final List<String> BASES = List.of("application.yaml", "application.yml", "application.properties");
    private static final Pattern FILE = Pattern.compile("application(-[^.]+)?\\.(yaml|yml|properties)");
    // Anahtar parçası aranır (find), satırın tamamı değil: baştaki ve sondaki ".*" geri izleme demekti.
    private static final Pattern SECRET_KEY = Pattern.compile("password|secret|credentials|private-key|api-key");
    // Sahiplenici niceleyiciler (*+, ++): bir boşluk iki \s*'tan hangisine ait diye geri dönülmez.
    private static final Pattern YAML_ENTRY = Pattern.compile("^\\s*+-?\\s*+([\\w.\\[\\]-]++)\\s*+:\\s*+(.*)$");
    private static final Pattern PROPERTIES_ENTRY = Pattern.compile("^\\s*+([\\w.\\[\\]-]++)\\s*+[=:]\\s*+(.*)$");

    private ConfigurationSecrets() {}

    /** Sır yazılı satırlar, {@code dosya:satır: anahtar} biçiminde; yoksa boş. */
    static List<String> find(ClassLoader classLoader) {
        List<String> found = new ArrayList<>();
        for (Path file : files(classLoader)) {
            found.addAll(secretsIn(file));
        }
        return found;
    }

    private static Set<Path> files(ClassLoader classLoader) {
        Set<Path> directories = new LinkedHashSet<>();
        for (String base : BASES) {
            try {
                for (URL url : Collections.list(classLoader.getResources(base))) {
                    if ("file".equals(url.getProtocol())) {
                        Path parent = Path.of(url.toURI()).getParent();
                        if (parent != null) {
                            directories.add(parent);
                        }
                    }
                }
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            } catch (URISyntaxException exception) {
                throw new IllegalStateException(exception);
            }
        }
        Set<Path> files = new LinkedHashSet<>();
        for (Path directory : directories) {
            try (Stream<Path> entries = Files.list(directory)) {
                entries.filter(entry ->
                                FILE.matcher(entry.getFileName().toString()).matches())
                        .sorted()
                        .forEach(files::add);
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
        return files;
    }

    private static List<String> secretsIn(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        Pattern entry = file.getFileName().toString().endsWith(".properties") ? PROPERTIES_ENTRY : YAML_ENTRY;
        List<String> found = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.strip().startsWith("#")) {
                continue;
            }
            Matcher matcher = entry.matcher(line);
            if (!matcher.matches()) {
                continue;
            }
            String key = matcher.group(1).toLowerCase(Locale.ROOT);
            String value = unquote(stripComment(matcher.group(2)).strip());
            String lastPart = key.substring(key.lastIndexOf('.') + 1);
            if (SECRET_KEY.matcher(lastPart).find() && !value.isEmpty() && !value.startsWith("${")) {
                found.add(file.getFileName() + ":" + (index + 1) + ": " + matcher.group(1));
            }
        }
        return found;
    }

    private static String unquote(String value) {
        boolean quoted = value.length() >= 2
                && ((value.startsWith("\"") && value.endsWith("\"")) || (value.startsWith("'") && value.endsWith("'")));
        return quoted ? value.substring(1, value.length() - 1) : value;
    }

    private static String stripComment(String value) {
        int comment = value.indexOf(" #");
        return comment < 0 ? value : value.substring(0, comment);
    }
}
