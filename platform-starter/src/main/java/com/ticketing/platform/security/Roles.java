package com.ticketing.platform.security;

import java.util.List;

/**
 * Keycloak realm rolleri (ADR-0012, ADR-0014). {@code @PreAuthorize("hasRole('ORGANIZER')")} ifadelerinde bu adlar
 * kullanılır; Spring yetkiye {@code ROLE_} önekini kendisi ekler.
 *
 * <p>Hiyerarşi: {@code ADMIN > ORGANIZER > CUSTOMER}. {@code hasRole('CUSTOMER')} organizatöre ve yöneticiye de izin
 * verir; organizatör de bilet alabilir.
 */
public final class Roles {

    /** Bilet alır. */
    public static final String CUSTOMER = "CUSTOMER";

    /** Etkinlik oluşturur ve kendi etkinliklerini yönetir. */
    public static final String ORGANIZER = "ORGANIZER";

    /** Her şeyi yapar; sahiplik kuralından da muaftır. */
    public static final String ADMIN = "ADMIN";

    /** Tüm roller, en az yetkiliden en çoğa. API belgesi bir işleme hangi rollerin girebildiğini bununla yazar (ADR-0015). */
    public static final List<String> ALL = List.of(CUSTOMER, ORGANIZER, ADMIN);

    private Roles() {}
}
