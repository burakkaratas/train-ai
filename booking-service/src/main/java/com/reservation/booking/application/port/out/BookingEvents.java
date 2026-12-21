package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.Booking;
import java.time.Instant;

/**
 * Çıkış portu: rezervasyonun durum değişikliği olayı (ADR-0072). Durum veritabanına yazıldıktan sonra çağrılır; olay
 * rezervasyonun o anki halini taşır (açıldı, ödendi, satılamadı, süresi doldu).
 *
 * <p><b>Olay kaybolabilir.</b> Yazma ile yayın arasında süreç ölürse ya da broker'a ulaşılamazsa rezervasyon yazılmış,
 * olay yayınlanmamış olur; yayın hatası isteği düşürmez, loglanır. Yazma ve yayının birlikte tutarlı olması outbox'la
 * gelir (step-10).
 */
public interface BookingEvents {

    /** Rezervasyonun şimdiki durumunu {@code occurredAt} anıyla yayınlar. */
    void publish(Booking booking, Instant occurredAt);
}
