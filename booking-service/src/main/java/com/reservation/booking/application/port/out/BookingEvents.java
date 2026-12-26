package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.Booking;
import java.time.Instant;

/**
 * Çıkış portu: rezervasyonun durum değişikliği olayı (ADR-0072). Durum veritabanına yazıldıktan sonra çağrılır; olay
 * rezervasyonun o anki halini taşır (açıldı, ödeme istendi, ödendi, satılamadı, süresi doldu). Ödeme isteği
 * ({@link #paymentRequested}) koreografinin ilk adımı (ADR-0074): payment onu dinleyip parayı alır.
 *
 * <p><b>Olay kaybolabilir.</b> Yazma ile yayın arasında süreç ölürse ya da broker'a ulaşılamazsa rezervasyon yazılmış,
 * olay yayınlanmamış olur; yayın hatası isteği düşürmez, loglanır. Yazma ve yayının birlikte tutarlı olması outbox'la
 * gelir (step-10).
 */
public interface BookingEvents {

    /** Rezervasyonun şimdiki durumunu {@code occurredAt} anıyla yayınlar. */
    void publish(Booking booking, Instant occurredAt);

    /**
     * Müşterinin ödeme isteği (ADR-0074): {@code PAYING} rezervasyon, yöntemi ve ödemenin anahtarıyla.
     *
     * @param requestKey payment'ın tekrarlanabilirlik anahtarı: aynı istek iki kez gelirse para bir kez alınır
     */
    void paymentRequested(Booking booking, String method, String requestKey, Instant occurredAt);

    /**
     * İptal reddedildi (ADR-0094): rezervasyon onaya döndü, olay {@code CANCEL_REJECTED} türünde (rezervasyonun
     * durumundan türeyen {@code CONFIRMED} değil: müşteriye "iptal edilemedi" denir, okuma modeli onayı yeniden yazar).
     *
     * @param reason inventory'nin ret kodu
     */
    void cancellationRejected(Booking booking, String reason, Instant occurredAt);
}
