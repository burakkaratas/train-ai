package com.reservation.backoffice.adapter.in.ui;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Verinin anı (ADR-0078): rapor okuma modelinden gelir ve anlık değildir. Yönetici rakamın hangi ana ait olduğunu
 * görür; saat UTC, sunucunun ve okuma modelinin saatiyle aynı.
 */
final class AsOf {

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC);

    private AsOf() {}

    static String label(@Nullable Instant asOf) {
        return asOf == null ? "Okuma modeli henüz yenilenmedi" : "Veri " + TIME.format(asOf) + " UTC itibarıyla";
    }

    /** Sahipten okunan veri: okuma modeli yok, an isteğin kendisi. */
    static String source(Instant now) {
        return "Sahip servisten, " + TIME.format(now) + " UTC";
    }
}
