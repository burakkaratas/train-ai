package com.reservation.payment.application.port.in;

import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.PaymentSubject;
import java.util.UUID;

/**
 * Giriş portu: komutla gelen ödeme isteği (ADR-0076): saga rezervasyonun, membership üyelik döneminin (ADR-0104) parasını
 * aldırır. Sonuç konusunun topic'ine yazılır; çağırana bir şey dönmez.
 */
public interface PaymentRequests {

    /**
     * Konunun parasını alır; sonucu ({@code CAPTURED}, {@code DECLINED}, sağlayıcıya ulaşılamazsa {@code FAILED})
     * yayınlar. Tekrarlanabilir: aynı {@code requestKey} ikinci kez gelirse para yeniden alınmaz, ilk ödemenin sonucu
     * yeniden yayınlanır (sürüyorsa bir şey yapılmaz, sonucu ilk istek ya da takılı ödeme işi yayınlar). Konunun
     * başka bir anahtarla etkin ödemesi varsa istek atlanır.
     *
     * @param requestKey isteğin anahtarı (isteyen türetir)
     */
    void request(
            PaymentSubject subject, UUID customerId, UUID providerId, Money amount, String method, String requestKey);
}
