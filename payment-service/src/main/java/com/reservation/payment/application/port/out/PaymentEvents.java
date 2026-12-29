package com.reservation.payment.application.port.out;

import com.reservation.payment.domain.Payment;
import java.time.Instant;

/**
 * Çıkış portu: ödemenin sonucu olayı (ADR-0074). Durum veritabanına yazıldıktan sonra çağrılır: para alındı, reddedildi,
 * sağlayıcıya ulaşılamadı, iade edildi. Olay yazmayla aynı işlemde outbox'a girer (ADR-0075). Konusuna göre ayrı topic
 * (ADR-0104): rezervasyonunki {@code payment.events}, üyelik döneminki {@code membership-payment.events}.
 */
public interface PaymentEvents {

    /** Ödemenin şimdiki sonucunu yayınlar; sonuçlanmamış ({@code PENDING}) ödeme yayınlanmaz. */
    void publish(Payment payment, Instant occurredAt);
}
