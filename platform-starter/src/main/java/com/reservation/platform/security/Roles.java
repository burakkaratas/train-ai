package com.reservation.platform.security;

import java.util.List;

/**
 * Keycloak realm rolleri (ADR-0012, ADR-0014). {@code @PreAuthorize("hasRole('PROVIDER')")} ifadelerinde bu adlar
 * kullanılır; Spring yetkiye {@code ROLE_} önekini kendisi ekler.
 *
 * <p>Hiyerarşi: {@code ADMIN > PROVIDER > CUSTOMER}. {@code hasRole('CUSTOMER')} sağlayıcıya ve yöneticiye de izin
 * verir; sağlayıcı de bilet alabilir.
 */
public final class Roles {

    /** Bilet alır. */
    public static final String CUSTOMER = "CUSTOMER";

    /** Etkinlik oluşturur ve kendi etkinliklerini yönetir. */
    public static final String PROVIDER = "PROVIDER";

    /** Her şeyi yapar; sahiplik kuralından da muaftır. */
    public static final String ADMIN = "ADMIN";

    /**
     * Servis hesabı: yalnızca servisler arası çağrılar (ADR-0041). Hiyerarşinin dışında: {@code ADMIN} onu kapsamaz,
     * o da {@code CUSTOMER}'ı kapsamaz. Bir kullanıcı servis uç noktasına, bir servis kullanıcı uç noktasına giremez.
     */
    public static final String SERVICE = "SERVICE";

    /**
     * Tüm roller: kullanıcı rolleri en az yetkiliden en çoğa, sonra servis rolü. API belgesi bir işleme hangi rollerin
     * girebildiğini bununla yazar (ADR-0015).
     */
    public static final List<String> ALL = List.of(CUSTOMER, PROVIDER, ADMIN, SERVICE);

    private Roles() {}
}
