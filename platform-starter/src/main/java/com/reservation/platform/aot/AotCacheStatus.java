package com.reservation.platform.aot;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.lang.management.ManagementFactory;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

/**
 * Açılışta AOT cache'in durumu tek log satırında (ADR-0067). JVM uymayan bir cache'i sessizce reddedip devam eder
 * ({@code -Xlog:aot} kapalıysa hiçbir iz yok): açılış süresi beklenenden uzunsa önce bu satıra bakılır. Değerler
 * HotSpot'un kendi bayraklarından okunur: {@code AOTCache} verilen dosya, {@code AOTMode} kip, {@code UseSharedSpaces}
 * arşivin gerçekten eşlenip eşlenmediği (eşlenemeyen arşivde HotSpot bunu kapatır).
 */
public final class AotCacheStatus implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(AotCacheStatus.class);

    /**
     * JVM'in bu açılıştaki AOT cache durumu.
     *
     * @param cache {@code -XX:AOTCache} ile verilen dosya; verilmediyse null
     * @param mode {@code AOTMode} (auto, on, off, record, create); bayrak yoksa null
     * @param sharing arşiv (AOT cache ya da JDK'nın varsayılan CDS arşivi) eşlendi mi; bayrak yoksa null
     */
    public record Status(
            @Nullable String cache,
            @Nullable String mode,
            @Nullable Boolean sharing) {

        /** Bir AOT cache dosyası verildi ve JVM onu kullanıyor. */
        public boolean usesAotCache() {
            return cache != null && Boolean.TRUE.equals(sharing);
        }
    }

    /** Bayrakları HotSpot'tan okur; HotSpot olmayan ya da bayrağı bilmeyen JVM'de alan null kalır. */
    public static Status read() {
        HotSpotDiagnosticMXBean hotSpot;
        try {
            hotSpot = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        } catch (IllegalArgumentException e) {
            return new Status(null, null, null);
        }
        String cache = option(hotSpot, "AOTCache");
        String sharing = option(hotSpot, "UseSharedSpaces");
        return new Status(
                cache == null || cache.isBlank() ? null : cache,
                option(hotSpot, "AOTMode"),
                sharing == null ? null : Boolean.valueOf(sharing));
    }

    private static @Nullable String option(HotSpotDiagnosticMXBean hotSpot, String name) {
        try {
            return hotSpot.getVMOption(name).getValue();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Status status = read();
        if (status.cache() == null) {
            LOG.info("AOT cache yok (-XX:AOTCache verilmedi); JDK'nın varsayılan CDS arşivi: {}", status.sharing());
        } else if (status.usesAotCache()) {
            LOG.info("AOT cache kullanılıyor: {} (AOTMode={})", status.cache(), status.mode());
        } else {
            LOG.warn(
                    "AOT cache verildi ama kullanılamadı: {} (AOTMode={}); JVM bayrakları ya da sınıf yolu eğitim"
                            + " koşusundan farklı, -Xlog:aot nedenini yazar",
                    status.cache(),
                    status.mode());
        }
    }
}
