package com.reservation.booking.application.port.in;

/**
 * Giriş portu: sağlayıcısı yazılmamış eski rezervasyonların ve ödemelerinin doldurulması (ADR-0057). step-05.15'ten
 * önce açılmış rezervasyonlarda {@code provider_id} yok; değer inventory'de (etkinliğin sağlayıcısı, kaynağın sahibi).
 * Genişlet, doldur, daralt: sütun boş olabilir (genişletme), bu iş doldurur, {@code NOT NULL} sonraki bir adımda
 * (daraltma).
 */
public interface ProviderBackfill {

    /**
     * Kapanmış rezervasyonların sağlayıcısını inventory'den alır, önce ödemelerine (payment) sonra rezervasyona yazar.
     * Bir rezervasyon yarıda kalırsa (bir servise ulaşılamadı) sonraki turda yeniden denenir; tekrarlanabilir.
     *
     * @return sağlayıcısı yazılan rezervasyon sayısı
     */
    int fillProviders();
}
