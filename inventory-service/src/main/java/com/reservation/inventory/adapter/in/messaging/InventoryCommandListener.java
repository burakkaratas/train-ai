package com.reservation.inventory.adapter.in.messaging;

import com.reservation.events.saga.InventoryCommand;
import com.reservation.events.saga.QuantityAllocation;
import com.reservation.events.saga.RangeAllocation;
import com.reservation.events.saga.SlotAllocation;
import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.commands}'ın dinleyicisi (ADR-0076): parası alınan rezervasyonun tutması müşteri adına satılır
 * (CONFIRM_SALE) ya da iptal edilen rezervasyonun satışı geri alınır (RELEASE_SALE, ADR-0094); sonuç {@code inventory.events}'e
 * yazılır, saga onu bekler. Ayırma komutta gelir: inventory
 * rezervasyonu ayrıca bilmez.
 *
 * <p>Arıza (Redis, veritabanı) fırlar: platformun hata işleyicisi yeniden dener, denemeler biterse
 * {@code inventory.commands.DLT}'ye yazar; saga süresi geçen komutu yeniden gönderir. Satış onayı tekrarlanabilir: tekrar
 * gelen komut aynı satışı yayınlar.
 */
@Component
class InventoryCommandListener {

    static final String TOPIC = "inventory.commands";

    private static final Logger LOG = LoggerFactory.getLogger(InventoryCommandListener.class);

    private final BookingSales sales;

    InventoryCommandListener(BookingSales sales) {
        this.sales = sales;
    }

    @KafkaListener(topics = TOPIC)
    void on(InventoryCommand command) {
        switch (command.getType()) {
            case CONFIRM_SALE -> sales.sell(allocation(command), UUID.fromString(command.getPaymentId()));
            case RELEASE_SALE -> {
                String reason = command.getReason();
                if (reason == null) {
                    LOG.atWarn()
                            .addKeyValue("event.id", command.getEventId())
                            .log("Release command without its reason, skipped");
                    return;
                }
                sales.release(allocation(command), UUID.fromString(command.getPaymentId()), reason);
            }
            // Saga yeni bir komut ekledi: bu sürüm onu tanımıyor, şema evriminin beklenen hali.
            case UNKNOWN ->
                LOG.atWarn()
                        .addKeyValue("event.id", command.getEventId())
                        .addKeyValue("inventory.command.type", command.getType().name())
                        .log("Inventory command not known, skipped");
        }
    }

    static BookingAllocation allocation(InventoryCommand command) {
        UUID booking = UUID.fromString(command.getBookingId());
        UUID holder = UUID.fromString(command.getCustomerId());
        return switch (command.getAllocation()) {
            case SlotAllocation slot ->
                new BookingAllocation(
                        booking, holder, hold(slot.getHoldId()), new Target.Slot(new EventId(uuid(slot.getEventId()))));
            case QuantityAllocation quantity ->
                new BookingAllocation(
                        booking,
                        holder,
                        hold(quantity.getHoldId()),
                        new Target.Quantity(
                                new EventId(uuid(quantity.getEventId())), new SectionCode(quantity.getSection())));
            case RangeAllocation range ->
                new BookingAllocation(
                        booking,
                        holder,
                        hold(range.getHoldId()),
                        new Target.Range(new ResourceId(uuid(range.getResourceId()))));
            // Üretilen sınıflar dışında bir nesne gelemez (deserializer şemanın birleşimini okur).
            default -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }

    private static HoldId hold(String value) {
        return new HoldId(uuid(value));
    }

    private static UUID uuid(String value) {
        return UUID.fromString(value);
    }
}
