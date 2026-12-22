package com.reservation.payment.application.port.in;

import com.reservation.payment.domain.Money;
import java.util.UUID;

/**
 * Giriş portu: olayla gelen ödeme isteği (ADR-0074, koreografi). booking'in {@code PAYMENT_REQUESTED} olayını dinleyen
 * adapter çağırır. Sonuç {@code payment.events}'e yazılır; çağırana bir şey dönmez.
 */
public interface PaymentRequests {

    /**
     * Rezervasyonun parasını alır; sonucu ({@code CAPTURED}, {@code DECLINED}, sağlayıcıya ulaşılamazsa {@code FAILED})
     * yayınlar. Tekrarlanabilir: aynı {@code requestKey} ikinci kez gelirse para yeniden alınmaz, ilk ödemenin sonucu
     * yeniden yayınlanır (sürüyorsa bir şey yapılmaz, sonucu ilk istek ya da takılı ödeme işi yayınlar). Rezervasyonun
     * başka bir anahtarla etkin ödemesi varsa istek atlanır.
     *
     * @param requestKey isteğin anahtarı (booking türetir)
     */
    void request(UUID bookingId, UUID customerId, UUID providerId, Money amount, String method, String requestKey);
}
