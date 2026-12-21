package com.reservation.platform.aot;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

/**
 * Açılışta AOT cache'in durumu tek log satırında (ADR-0067). JVM uymayan bir cache'i sessizce reddedip devam eder
 * ({@code -Xlog:aot} kapalıysa hiçbir iz yok): açılış süresi beklenenden uzunsa önce bu satıra bakılır.
 *
 * <p>Verilen dosya ve kip HotSpot'un {@code AOTCache} ve {@code AOTMode} bayraklarından okunur. Arşivin gerçekten
 * eşlenip eşlenmediğini söyleyen bir bayrak JDK 25'te yoktur ({@code UseSharedSpaces} kaldırıldı; CI'da görüldü), JVM'in
 * kendi API'si de yok: Linux'ta sürecin bellek haritası ({@code /proc/self/maps}) okunur, eşlenmiş {@code .aot} ve
 * {@code .jsa} dosyaları listelenir. Reddedilen cache haritada görünmez; JDK'nın varsayılan CDS arşivi
 * ({@code classes.jsa}) cache yokken bile görünür. Harita okunamayan yerde (Windows) eşleme bilinmez.
 */
public final class AotCacheStatus implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(AotCacheStatus.class);
    private static final Path MEMORY_MAP = Path.of("/proc/self/maps");

    /**
     * JVM'in bu açılıştaki AOT cache durumu.
     *
     * @param cache {@code -XX:AOTCache} ile verilen dosya; verilmediyse null
     * @param mode {@code -XX:AOTMode} (auto, on, off, record, create); verilmediyse null
     * @param mappedArchives sürecin belleğine eşlenmiş arşiv dosyaları ({@code .aot}, {@code .jsa}); harita okunamadıysa null
     */
    public record Status(
            @Nullable String cache,
            @Nullable String mode,
            @Nullable List<String> mappedArchives) {

        /** Bir AOT cache dosyası verildi ve bellekte eşli duruyor, yani JVM onu kullanıyor. */
        public boolean usesAotCache() {
            if (cache == null || mappedArchives == null) {
                return false;
            }
            String name = Path.of(cache).getFileName().toString();
            return mappedArchives.stream().anyMatch(archive -> archive.endsWith("/" + name) || archive.equals(name));
        }

        /** Herhangi bir arşiv eşli mi (AOT cache ya da JDK'nın varsayılan CDS arşivi); harita okunamadıysa null. */
        public @Nullable Boolean sharing() {
            return mappedArchives == null ? null : !mappedArchives.isEmpty();
        }
    }

    /** Bayrakları HotSpot'tan, eşlemeyi bellek haritasından okur; HotSpot olmayan JVM'de bayrak alanları null kalır. */
    public static Status read() {
        return new Status(blankToNull(vmOption("AOTCache")), blankToNull(vmOption("AOTMode")), mappedArchives());
    }

    private static @Nullable String vmOption(String name) {
        try {
            return ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                    .getVMOption(name)
                    .getValue();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** Haritanın her satırı: adres, izinler, ofset, aygıt, inode ve varsa dosya yolu; yol son sütundur. */
    static @Nullable List<String> mappedArchives() {
        if (!Files.isReadable(MEMORY_MAP)) {
            return null;
        }
        try (Stream<String> lines = Files.lines(MEMORY_MAP)) {
            return lines.map(line -> line.substring(line.lastIndexOf(' ') + 1))
                    .filter(path -> path.endsWith(".aot") || path.endsWith(".jsa"))
                    .distinct()
                    .toList();
        } catch (IOException | java.io.UncheckedIOException e) {
            return null;
        }
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Status status = read();
        if (status.cache() == null) {
            LOG.info("AOT cache yok (-XX:AOTCache verilmedi); eşli arşivler: {}", status.mappedArchives());
        } else if (status.usesAotCache()) {
            LOG.info("AOT cache kullanılıyor: {} (AOTMode={})", status.cache(), status.mode());
        } else if (status.mappedArchives() == null) {
            LOG.info(
                    "AOT cache verildi: {} (AOTMode={}); eşleme bu platformda okunamıyor",
                    status.cache(),
                    status.mode());
        } else {
            LOG.warn(
                    "AOT cache verildi ama eşlenmedi: {} (AOTMode={}); JVM bayrakları ya da sınıf yolu eğitim koşusundan"
                            + " farklı, -Xlog:aot nedenini yazar; eşli arşivler: {}",
                    status.cache(),
                    status.mode(),
                    status.mappedArchives());
        }
    }
}
