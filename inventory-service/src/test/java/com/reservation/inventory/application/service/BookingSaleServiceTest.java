package com.reservation.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

/** Ödenen rezervasyonun satışı (ADR-0076): ayırma saga'nın komutunda gelir, satış her türün kendi onayıyla. */
class BookingSaleServiceTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final UUID BOOKING = UUID.randomUUID();
    static final UUID HOLDER = UUID.randomUUID();
    static final UUID PAYMENT = UUID.randomUUID();
    static final HoldId HOLD = HoldId.newId(NOW.toEpochMilli());
    static final EventId EVENT = new EventId(UUID.randomUUID());

    final SlotHoldCommands slots = mock(SlotHoldCommands.class);
    final QuantityHoldCommands quantities = mock(QuantityHoldCommands.class);
    final RangeHoldCommands ranges = mock(RangeHoldCommands.class);
    final Events events = new Events();
    final BookingSaleService service = new BookingSaleService(
            slots,
            quantities,
            ranges,
            events,
            Clock.fixed(NOW, ZoneOffset.UTC),
            TransactionOperations.withoutTransaction());

    @Test
    void eachKindIsSoldWithItsOwnConfirmation() {
        SectionCode floor = new SectionCode("FLOOR");
        ResourceId court = new ResourceId(UUID.randomUUID());
        BookingAllocation slot = allocation(BOOKING, new Target.Slot(EVENT));
        BookingAllocation quantity = allocation(UUID.randomUUID(), new Target.Quantity(EVENT, floor));
        BookingAllocation range = allocation(UUID.randomUUID(), new Target.Range(court));
        for (BookingAllocation allocation : List.of(slot, quantity, range)) {
            service.sell(allocation, PAYMENT);
        }

        verify(slots).confirm(EVENT, HOLD, HOLDER, BookingSaleService.SOLD_BY);
        verify(quantities).confirm(EVENT, floor, HOLD, HOLDER, BookingSaleService.SOLD_BY);
        verify(ranges).confirm(court, HOLD, HOLDER, BookingSaleService.SOLD_BY);
        assertThat(events.calls)
                .containsExactly(
                        "sold " + slot.bookingId() + " " + PAYMENT,
                        "sold " + quantity.bookingId() + " " + PAYMENT,
                        "sold " + range.bookingId() + " " + PAYMENT);
    }

    /** Tutma düştü ya da başkasının: satılamadı, nedeniyle yayınlanır (saga iade ettirir); hata dinleyiciye dönmez. */
    @Test
    void aRejectedConfirmationIsPublished() {
        when(slots.confirm(any(), any(), any(), any()))
                .thenThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", HOLD.value()));

        service.sell(allocation(BOOKING, new Target.Slot(EVENT)), PAYMENT);

        assertThat(events.calls).containsExactly("rejected " + BOOKING + " " + PAYMENT + " INV-BUS-0012");
    }

    private static BookingAllocation allocation(UUID booking, Target target) {
        return new BookingAllocation(booking, HOLDER, HOLD, target);
    }

    static class Events implements SaleEvents {

        final List<String> calls = new ArrayList<>();

        @Override
        public void sold(BookingAllocation allocation, UUID paymentId, Instant occurredAt) {
            calls.add("sold " + allocation.bookingId() + " " + paymentId);
        }

        @Override
        public void rejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt) {
            calls.add("rejected " + allocation.bookingId() + " " + paymentId + " " + rejection);
        }
    }
}
