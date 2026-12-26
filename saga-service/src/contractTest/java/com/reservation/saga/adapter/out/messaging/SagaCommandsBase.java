package com.reservation.saga.adapter.out.messaging;

import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Command;
import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * saga'nın komutlarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0076, iptal ADR-0094): payment, inventory ve booking için
 * ({@code contracts/<tüketici>}). Tetik yayıncıyı ({@link OutboxSagaCommands}) gerçek eşlemesiyle çağırır, broker yerine
 * platformun outbox'ı yakalar (ADR-0075); üretilen test yakalanan komutu sözleşmenin gövdesine karşı sınar.
 *
 * <p>Kimlikler katılımcıların olay sözleşmelerindekiyle aynı düzende: {@code bx} rezervasyon, {@code 9x} ödeme,
 * {@code cx} etkinlik, {@code dx} tutma, {@code fx} kaynak; saga'nın kendi kimliği {@code ax}.
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class SagaCommandsBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID PROVIDER = uuid("a1");
    static final Instant AT = Instant.parse("2026-12-22T10:01:00Z");

    @Autowired
    SentMessages sent;

    private OutboxSagaCommands commands;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        commands = new OutboxSagaCommands(sent.outbox());
    }

    /** Parayı al: tutar, müşteri, sağlayıcı, yöntem ve isteğin anahtarı (aynı anahtar ikinci ödemeyi açmaz). */
    public void paymentCharge() {
        BookingSnapshot booking = booking("b3", new Allocation.Quantity(uuid("c3"), "FLOOR", uuid("d3")), "480.00");
        commands.send(saga("a3", booking), new Command.Charge(booking), AT);
    }

    /** Satılamayanın parasını geri ver. */
    public void paymentRefund() {
        BookingSnapshot booking = booking("b5", new Allocation.Slot(uuid("c5"), uuid("d5")), "250.00");
        commands.send(saga("a5", booking), new Command.Refund(uuid("95")), AT);
    }

    public void inventoryConfirmSlot() {
        BookingSnapshot booking = booking("b1", new Allocation.Slot(uuid("c1"), uuid("d1")), "250.00");
        commands.send(saga("a1", booking), new Command.ConfirmSale(booking, uuid("91")), AT);
    }

    public void inventoryConfirmQuantity() {
        BookingSnapshot booking = booking("b3", new Allocation.Quantity(uuid("c3"), "FLOOR", uuid("d3")), "480.00");
        commands.send(saga("a3", booking), new Command.ConfirmSale(booking, uuid("93")), AT);
    }

    public void inventoryConfirmRange() {
        BookingSnapshot booking = booking("b2", new Allocation.Range(uuid("f1"), uuid("d2")), "1200.00");
        commands.send(saga("a2", booking), new Command.ConfirmSale(booking, uuid("92")), AT);
    }

    public void bookingConfirm() {
        BookingSnapshot booking = booking("b3", new Allocation.Quantity(uuid("c3"), "FLOOR", uuid("d3")), "480.00");
        commands.send(saga("a3", booking), new Command.ConfirmBooking(uuid("93")), AT);
    }

    public void bookingReopen() {
        BookingSnapshot booking = booking("b4", new Allocation.Slot(uuid("c4"), uuid("d4")), "250.00");
        commands.send(saga("a4", booking), new Command.ReopenBooking("INSUFFICIENT_FUNDS"), AT);
    }

    public void bookingFail() {
        BookingSnapshot booking = booking("b5", new Allocation.Slot(uuid("c5"), uuid("d5")), "250.00");
        commands.send(saga("a5", booking), new Command.FailBooking(uuid("95")), AT);
    }

    /** İptal (ADR-0094): aralık satışını geri al, müşterinin iptali nedeniyle. */
    public void inventoryReleaseRange() {
        BookingSnapshot booking = cancellation("b8", new Allocation.Range(uuid("f1"), uuid("d8")), "1200.00");
        commands.send(saga("a8", booking), new Command.ReleaseSale(booking, uuid("98"), "CUSTOMER"), AT);
    }

    /** İade edildi: rezervasyonu ödemesiyle iptal et. */
    public void bookingCancel() {
        BookingSnapshot booking = cancellation("b8", new Allocation.Range(uuid("f1"), uuid("d8")), "1200.00");
        commands.send(saga("a8", booking), new Command.CancelBooking(uuid("98")), AT);
    }

    /** Geri alma reddedildi: rezervasyonu onaylı bırak, inventory'nin koduyla. */
    public void bookingKeep() {
        BookingSnapshot booking = cancellation("b9", new Allocation.Slot(uuid("c9"), uuid("d9")), "250.00");
        commands.send(saga("a9", booking), new Command.KeepBooking("INV-BUS-0021"), AT);
    }

    /** İptal saga'sının görüntüsü: yöntem yok, anahtar rezervasyondan ve sürümünden (ADR-0094). */
    private static BookingSnapshot cancellation(String id, Allocation allocation, String amount) {
        return new BookingSnapshot(
                uuid(id),
                CUSTOMER,
                PROVIDER,
                new BigDecimal(amount),
                "TRY",
                null,
                "cancel:" + uuid(id) + ":4",
                allocation);
    }

    private static BookingSnapshot booking(String id, Allocation allocation, String amount) {
        return new BookingSnapshot(
                uuid(id),
                CUSTOMER,
                PROVIDER,
                new BigDecimal(amount),
                "TRY",
                "card",
                "0193f0a0-0000-3000-8000-0000000000e3",
                allocation);
    }

    /** Komutun saga'sı: eşleme yalnızca kimliğini ve rezervasyonunu okur, durumu önemsiz. */
    private static Saga saga(String id, BookingSnapshot booking) {
        return new Saga(uuid(id), booking, SagaStatus.CHARGING, null, null, null, 0, AT, 0, AT, AT);
    }

    private static UUID uuid(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }
}
