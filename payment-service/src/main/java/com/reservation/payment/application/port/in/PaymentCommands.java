package com.reservation.payment.application.port.in;

import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Ödeme use case'leri (ADR-0047). Tekrarlanan isteği use case değil, giriş adapter'ı (Idempotency-Key) ayırır. */
public interface PaymentCommands {

    /**
     * Rezervasyonun parasını alır. Sonuç {@code CAPTURED} ya da {@code DECLINED}; sağlayıcıya ulaşılamazsa ödeme
     * {@code FAILED} yazılır ve 502. Rezervasyonun etkin bir ödemesi varsa 409 ({@code PAY-BUS-0001}).
     *
     * @param providerId rezervasyonun sağlayıcısı (ADR-0057); step-05.15'ten önce açılmış rezervasyonda yok
     */
    Payment pay(UUID bookingId, UUID customerId, @Nullable UUID providerId, Money amount, String method);

    /**
     * Alınmış parayı geri verir. Durumla tekrarlanabilir: iade edilmiş ödeme olduğu gibi döner. Ödeme yoksa 404
     * ({@code PAY-BUS-0002}), alınmamışsa 409 ({@code PAY-BUS-0003}).
     */
    Payment refund(PaymentId id);

    /**
     * Takılı ödemeleri kapatır (ADR-0044, ADR-0047): sağlayıcıya gidip yanıtı yazılamamış ({@code PENDING} kalmış)
     * ödemenin sonucunu sağlayıcıya sorar. Sağlayıcı işlemi gördüyse sonucu ({@code CAPTURED} ya da {@code DECLINED}),
     * görmediyse {@code FAILED} yazılır. Tekrarlanabilir: kapanmış ödemeye dokunulmaz.
     *
     * @return kapatılan ödeme sayısı
     */
    int settleStalePayments();

    /**
     * Eski ödemelerin sağlayıcısı (ADR-0057): rezervasyonun sağlayıcısı yazılmamış ödemelerine yazılır. Tekrarlanabilir;
     * yazılmış sağlayıcıya dokunulmaz (bir rezervasyonun sağlayıcısı değişmez), ödemesi olmayan rezervasyon için bir şey
     * yapmaz.
     *
     * @return yazılan ödeme sayısı
     */
    int assignProvider(UUID bookingId, UUID providerId);
}
