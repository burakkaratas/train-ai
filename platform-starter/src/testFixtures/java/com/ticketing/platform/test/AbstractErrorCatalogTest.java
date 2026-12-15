package com.ticketing.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Hata kodları ve katalog, build sırasında (ADR-0016). Kod bir string olduğu için yazım hatasını derleyici yakalamaz;
 * bu test yakalar. Servis bu sınıfı boş bir alt sınıfla çalıştırır:
 *
 * <pre>{@code
 * class ErrorCatalogTest extends AbstractErrorCatalogTest {}
 * }</pre>
 *
 * <p>Kaynak kodu metin olarak tarar ({@code src/main/java}); Gradle testleri proje klasöründe çalıştırır. Denetimler:
 *
 * <ol>
 *   <li>Her kod {@code SERVİS-TİP-NUMARA} biçiminde.
 *   <li>Fırlatılan sınıf koddaki tiple uyuşuyor: {@code new BusinessException(..., "EVT-VAL-0001")} hatadır.
 *   <li>Kodda kullanılan her kodun katalogda mesajı var.
 *   <li>Katalogdaki her kod kodda kullanılıyor: ölü mesaj birikmez.
 *   <li>Servisin bütün kodları tek bir önekle başlıyor ({@code EVT}); öneki başka servis kullanamaz.
 *   <li>Mesajlar MessageFormat olarak okunabiliyor ve kesme işareti iki kez yazılmış ({@code token''ı}).
 *   <li>Aynı anahtar dosyada iki kez yok: {@code Properties} ikincisini sessizce kullanırdı.
 * </ol>
 */
public abstract class AbstractErrorCatalogTest {

    private static final String CODE = "[A-Z]{3}-[A-Z]{3}-\\d{4}";
    private static final Pattern CODE_LITERAL = Pattern.compile("\"(" + CODE + ")\"");
    private static final Pattern VALID_CODE = Pattern.compile("[A-Z]{3}-(BUS|VAL|API|SYS|SEC)-\\d{4}");
    // new BusinessException(Reason.CONFLICT, "EVT-BUS-0002", ...): aynı ifade içinde (; olmadan) ilk kod.
    private static final Pattern THROWN =
            Pattern.compile("new\\s+(Business|Validation|ApiCall|System)Exception\\s*\\(([^;]*?)\"(" + CODE + ")\"");
    private static final Map<String, String> TYPE_OF_CLASS =
            Map.of("Business", "BUS", "Validation", "VAL", "ApiCall", "API", "System", "SYS");
    // Tek kesme işareti: önünde ve arkasında başka kesme işareti yok.
    private static final Pattern SINGLE_QUOTE = Pattern.compile("(?<!')'(?!')");
    private static final String PLATFORM_CATALOG = "errors/platform-messages.properties";

    /** Taranan kaynak klasörü. */
    protected Path sources() {
        return Path.of("src", "main", "java");
    }

    /** Bu projenin kataloğu. */
    protected Path catalog() {
        return Path.of("src", "main", "resources", "errors", "messages.properties");
    }

    /** Katalogda kod olmayan anahtarlar (platform'un yanıt başlıkları). */
    protected boolean isCode(String key) {
        return !key.startsWith("problem.title.");
    }

    @Test
    void codesHaveTheRightFormat() {
        assertThat(usages())
                .filteredOn(usage -> !VALID_CODE.matcher(usage.code()).matches())
                .as("tip parçası BUS, VAL, API, SYS ya da SEC olmalı")
                .isEmpty();
    }

    @Test
    void thrownClassMatchesTheCodeType() {
        List<String> mismatches = new ArrayList<>();
        forEachSource((file, text) -> {
            Matcher thrown = THROWN.matcher(text);
            while (thrown.find()) {
                String expected = TYPE_OF_CLASS.get(thrown.group(1));
                String code = thrown.group(3);
                if (!code.substring(4, 7).equals(expected)) {
                    mismatches.add(location(file, text, thrown.start()) + ": " + thrown.group(1) + "Exception için "
                            + code + " (tip " + expected + " olmalı)");
                }
            }
        });
        assertThat(mismatches).isEmpty();
    }

    @Test
    void everyCodeHasAMessage() {
        Set<String> known = new TreeSet<>(ownCatalog().keySet());
        known.addAll(platformCatalog().keySet());
        assertThat(usages())
                .filteredOn(usage -> !known.contains(usage.code()))
                .as("katalogda mesajı olmayan kodlar: %s", catalog())
                .isEmpty();
    }

    @Test
    void everyMessageIsUsed() {
        Set<String> used = new TreeSet<>();
        usages().forEach(usage -> used.add(usage.code()));
        assertThat(ownCatalog().keySet())
                .filteredOn(this::isCode)
                .filteredOn(key -> !used.contains(key))
                .as("kodda kullanılmayan mesajlar: %s", catalog())
                .isEmpty();
    }

    @Test
    void codesShareOneServicePrefix() {
        Set<String> prefixes = new TreeSet<>();
        ownCatalog().keySet().stream().filter(this::isCode).forEach(key -> prefixes.add(key.substring(0, 3)));
        assertThat(prefixes).as("bir servisin kodları tek bir önekle başlar").hasSizeLessThanOrEqualTo(1);
        if (!catalog().endsWith("platform-messages.properties")) {
            assertThat(prefixes).as("PLT öneki platform-starter'ındır").doesNotContain("PLT");
        }
    }

    @Test
    void messagesAreValidMessageFormat() {
        Map<String, String> messages = new LinkedHashMap<>(ownCatalog());
        messages.forEach((key, message) -> {
            assertThat(SINGLE_QUOTE.matcher(message).find())
                    .as("%s: kesme işareti iki kez yazılır (token''ı): %s", key, message)
                    .isFalse();
            assertThat(new MessageFormat(message).format(new Object[] {"x", "y", "z"}))
                    .as(key)
                    .isNotBlank();
        });
    }

    @Test
    void keysAreNotDuplicated() throws IOException {
        List<String> keys = new ArrayList<>();
        for (String line : Files.readAllLines(catalog(), StandardCharsets.UTF_8)) {
            String trimmed = line.strip();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#") && trimmed.contains("=")) {
                keys.add(trimmed.substring(0, trimmed.indexOf('=')).strip());
            }
        }
        assertThat(keys).doesNotHaveDuplicates();
    }

    private record Usage(String code, String where) {}

    private List<Usage> usages() {
        List<Usage> usages = new ArrayList<>();
        forEachSource((file, text) -> {
            Matcher literal = CODE_LITERAL.matcher(text);
            while (literal.find()) {
                usages.add(new Usage(literal.group(1), location(file, text, literal.start())));
            }
        });
        return usages;
    }

    private void forEachSource(SourceVisitor visitor) {
        try (Stream<Path> files = Files.walk(sources())) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                visitor.visit(file, withoutComments(Files.readString(file, StandardCharsets.UTF_8)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Yorumları boşlukla değiştirir (satır numaraları korunur): Javadoc'taki örnek kodlar kullanım sayılmasın.
     * String ve text block içindeki {@code //} yorum değildir.
     */
    static String withoutComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (source.startsWith("\"\"\"", i)) {
                int end = source.indexOf("\"\"\"", i + 3);
                end = end < 0 ? source.length() : end + 3;
                out.append(source, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < source.length() && source.charAt(end) != c) {
                    end += source.charAt(end) == '\\' ? 2 : 1;
                }
                end = Math.min(end + 1, source.length());
                out.append(source, i, end);
                i = end;
            } else if (source.startsWith("//", i)) {
                while (i < source.length() && source.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (source.startsWith("/*", i)) {
                int end = source.indexOf("*/", i + 2);
                end = end < 0 ? source.length() : end + 2;
                for (int j = i; j < end; j++) {
                    out.append(source.charAt(j) == '\n' ? '\n' : ' ');
                }
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String location(Path file, String text, int offset) {
        long line = text.substring(0, offset).chars().filter(c -> c == '\n').count() + 1;
        return file + ":" + line;
    }

    private Map<String, String> ownCatalog() {
        assertThat(catalog()).as("her projenin bir kataloğu var (boş olabilir)").exists();
        try (var reader = Files.newBufferedReader(catalog(), StandardCharsets.UTF_8)) {
            return toMap(reader);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, String> platformCatalog() {
        try (InputStream in = Objects.requireNonNull(
                AbstractErrorCatalogTest.class.getClassLoader().getResourceAsStream(PLATFORM_CATALOG),
                PLATFORM_CATALOG)) {
            return toMap(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, String> toMap(java.io.Reader reader) throws IOException {
        Properties properties = new Properties();
        properties.load(reader);
        Map<String, String> map = new LinkedHashMap<>();
        properties.stringPropertyNames().forEach(key -> map.put(key, properties.getProperty(key)));
        return map;
    }

    @FunctionalInterface
    private interface SourceVisitor {
        void visit(Path file, String text) throws IOException;
    }
}
