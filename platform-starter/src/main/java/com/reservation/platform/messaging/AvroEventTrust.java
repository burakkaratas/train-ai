package com.reservation.platform.messaging;

import org.apache.avro.util.ClassSecurityValidator;

/**
 * Avro 1.12 adı şemadan gelen sınıfı yüklemeden önce denetler (CVE-2024-47561'in düzeltmesi): yalnızca güvenilir
 * sınıflar. Varsayılan liste {@code java.lang} ve {@code java.math}; olay şemalarından üretilen sınıflar
 * ({@code com.reservation.events}) eklenir, başka paket eklenmez (ADR-0072). Uygulamada
 * {@link ReservationKafkaAutoConfiguration} kurar; Spring'siz birim testi {@link #install()}'u kendisi çağırır.
 */
public final class AvroEventTrust {

    static final String EVENTS_PACKAGE = "com.reservation.events";

    private AvroEventTrust() {}

    /** Olay sınıflarını güvenilirlere ekler; tekrar çağrılınca bir şey değişmez. */
    public static synchronized void install() {
        ClassSecurityValidator.setGlobal(
                ClassSecurityValidator.composite(ClassSecurityValidator.DEFAULT, AvroEventTrust::isEvent));
    }

    static boolean isEvent(Class<?> type) {
        String name = type.getPackageName();
        return name.equals(EVENTS_PACKAGE) || name.startsWith(EVENTS_PACKAGE + ".");
    }
}
