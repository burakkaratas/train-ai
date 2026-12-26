package com.reservation.booking.application.port.in;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldRef;
import com.reservation.platform.concurrency.ExpectedVersion;
import java.util.UUID;

/** Giriş portu: rezervasyon açma (ADR-0046), ödeme (ADR-0047), süre aşımı (ADR-0044) ve iptal (ADR-0094). */
public interface BookingCommands {

    /**
     * Müşterinin inventory'deki tutmasına bir rezervasyon açar; fiyatı ve bitişi inventory'nin teklifinden alır.
     *
     * <ul>
     *   <li>Bu tutmanın rezervasyonu varsa ve aynı müşterinin aynı isteğiyse onu döner, inventory'ye gitmez
     *       ({@code created = false}).
     *   <li>Tutma yok, süresi doldu, satıldı ya da müşterinin değilse 404 ({@code BKG-BUS-0001}); başkasının
     *       rezervasyonu olan tutma da öyle.
     *   <li>Etkinlik satışta değilse 409 ({@code BKG-BUS-0002}).
     *   <li>inventory'ye ulaşılamazsa 502 ({@code PLT-API-0001}); başka bir hatası 502 ({@code PLT-API-0002}).
     * </ul>
     *
     * @param contact müşterinin e-postası ve dili (token'dan); sonraki olayların bildirimi buna gider (ADR-0072)
     */
    Placement place(HoldRef hold, UUID customerId, Contact contact);

    /**
     * Rezervasyonun ödemesini ister (ADR-0047, ADR-0074): rezervasyon {@code PAYING} olur, {@code PAYMENT_REQUESTED}
     * yayınlanır. Para alınması ve satış olaylarla ilerler (koreografi); sonucu müşteri rezervasyonu sorgulayarak görür.
     *
     * <ul>
     *   <li>Rezervasyon yok ya da başkasınınsa 404 ({@code BKG-BUS-0003}); ödeme beklemiyorsa (ödendi, düştü, ödemesi
     *       sürüyor) 409 ({@code BKG-BUS-0004}).
     *   <li>Ödeme reddedilirse ya da sağlayıcıya ulaşılamazsa rezervasyon yeniden ödeme bekler, nedeni
     *       {@code paymentFailure}'da; müşteri başka bir yöntemle, yeni bir anahtarla dener.
     *   <li>Para alındı ve satıldı: {@code CONFIRMED}. Para alındı ama inventory satamadı: para iade edilir,
     *       {@code FAILED}.
     * </ul>
     *
     * @param requestKey müşterinin isteğinin anahtarı (Idempotency-Key); payment'a giden anahtar ondan türetilir
     */
    Booking pay(BookingId id, UUID customerId, String paymentMethod, String requestKey);

    /**
     * Müşterinin iptali (ADR-0094): onaylı rezervasyon {@code CANCELLING} olur, {@code CANCEL_REQUESTED} yayınlanır.
     * Satışın geri alınması ve iade saga ile olaylarla ilerler; sonucu müşteri rezervasyonu sorgulayarak görür:
     * {@code CANCELLED} ya da inventory reddettiyse (etkinlik ya da aralık başlamış) yeniden {@code CONFIRMED}.
     *
     * <ul>
     *   <li>Rezervasyon yok ya da başkasınınsa 404 ({@code BKG-BUS-0003}); onaylı değilse 409 ({@code BKG-BUS-0008}).
     *   <li>{@code expected} rezervasyonun sürümüyle tutmuyorsa 412 ({@code PLT-BUS-0002}, ADR-0028).
     * </ul>
     */
    Booking cancel(BookingId id, UUID customerId, ExpectedVersion expected);

    /**
     * Süre aşımı taraması (ADR-0044, #65): tutmasının bitişinden {@code booking.expiry.grace} geçmiş, ödeme bekleyen
     * rezervasyonları {@code EXPIRED} yapar. Tekrarlayan iş cluster'da tek kopyada çağırır; tekrarlanabilir.
     * {@code PAYING} rezervasyona dokunulmaz: sonucu saga yazar (ADR-0076).
     *
     * @return kapanan rezervasyon sayısı
     */
    int expireDue();

    /**
     * Açılan ya da bulunan rezervasyon.
     *
     * @param created {@code false}: rezervasyon önceki bir istekle açılmıştı
     */
    record Placement(Booking booking, boolean created) {}
}
