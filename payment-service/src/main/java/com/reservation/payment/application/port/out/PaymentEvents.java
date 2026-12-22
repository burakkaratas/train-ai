package com.reservation.payment.application.port.out;

import com.reservation.payment.domain.Payment;
import java.time.Instant;

/**
 * Çıkış portu: ödemenin sonucu olayı (ADR-0074). Durum veritabanına yazıldıktan sonra çağrılır: para alındı, reddedildi,
 * sağlayıcıya ulaşılamadı, iade edildi. Ödemenin nereden açıldığına bakmaz (olay ya da HTTP); booking ve inventory
 * rezervasyonun ödemesini böyle öğrenir.
 *
 * <p><b>Olay kaybolabilir.</b> Yazma ile yayın arasında süreç ölürse olay yayınlanmamış olur; yayın hatası işi
 * düşürmez, loglanır. booking'in süre aşımı işi sonucu HTTP ile sorar (emniyet ağı); kalıcı çözüm outbox (step-10).
 */
public interface PaymentEvents {

    /** Ödemenin şimdiki sonucunu yayınlar; sonuçlanmamış ({@code PENDING}) ödeme yayınlanmaz. */
    void publish(Payment payment, Instant occurredAt);
}
