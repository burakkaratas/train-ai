package com.reservation.payment.application.port.out;

import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.PaymentId;
import java.util.Optional;

/**
 * Ödeme sağlayıcısı (ADR-0047): parayı alır ve geri verir. Sağlayıcının modeli (istekler, hata kodları) adapter'da
 * kalır; use case yalnızca bu portu bilir (anti-corruption layer). Şimdilik süreç içinde sahte bir sağlayıcı.
 *
 * <p>Sağlayıcıya ulaşılamazsa {@code ApiCallException} (502). Sağlayıcı ödeme kimliğini kendi tekrarlanabilirlik
 * anahtarı olarak alır: aynı kimlikle ikinci çağrı ikinci kez para almaz.
 */
public interface PaymentProvider {

    /** Parayı alır. {@code payment} sağlayıcının tekrarlanabilirlik anahtarıdır. */
    Charge charge(PaymentId payment, Money amount, String method);

    /** Alınmış parayı geri verir. */
    void refund(String reference, Money amount);

    /**
     * Ödemenin sağlayıcıdaki sonucu (ADR-0044): sağlayıcı bu kimlikle bir işlem gördüyse onun sonucu, görmediyse boş
     * (para alınmadı). Yanıtı kaybolan ödemeyi kapatmak için.
     */
    Optional<Charge> lookup(PaymentId payment);

    /** Sağlayıcının yanıtı: para alındı ya da reddedildi. */
    sealed interface Charge {}

    /**
     * Para alındı.
     *
     * @param reference sağlayıcıdaki işlemin kimliği; iade onunla yapılır
     */
    record Captured(String reference) implements Charge {}

    /**
     * Sağlayıcı reddetti.
     *
     * @param reason reddin nedeni, ör. {@code INSUFFICIENT_FUNDS}
     */
    record Declined(String reason) implements Charge {}
}
