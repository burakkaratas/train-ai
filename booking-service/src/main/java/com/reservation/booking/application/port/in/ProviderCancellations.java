package com.reservation.booking.application.port.in;

import java.util.UUID;

/**
 * Giriş portu: sağlayıcının iptali (ADR-0094). inventory'nin katalog olaylarını dinleyen adapter çağırır; etkinliğin
 * ya da kaynağın onaylı rezervasyonları tek tek iptale girer ({@code CANCELLING}, {@code CANCEL_REQUESTED}), her biri
 * kendi saga'sıyla geri alınır ve iade edilir. Tekrarlanabilir: olay ikinci kez gelirse onaylı rezervasyon kalmamıştır.
 * Ödeme bekleyen rezervasyonun tutması inventory'de kalktı, süre aşımı kapatır; ödemesi sürenin satışı inventory'de
 * reddedilir, saga iade eder.
 */
public interface ProviderCancellations {

    /**
     * Etkinlik iptal edildi: slot ve adet rezervasyonları.
     *
     * @return iptale giren rezervasyon sayısı
     */
    int eventCancelled(UUID eventId);

    /**
     * Kaynak kapatıldı: aralık rezervasyonları.
     *
     * @return iptale giren rezervasyon sayısı
     */
    int resourceClosed(UUID resourceId);
}
