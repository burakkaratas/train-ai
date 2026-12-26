package com.reservation.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.application.port.out.SaleReleases;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.SlotStatus;
import com.reservation.inventory.domain.SoldUnits;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Ödenen rezervasyonun satışı (ADR-0076): ayırma saga'nın komutunda gelir, satış her türün kendi onayıyla. Satış olayı
 * sağlayıcıyı ve satılanı taşır (ADR-0083): slotlarda bölüm başına sayı. İptalde satış geri alınır (ADR-0094): iade
 * kuralı burada.
 */
class BookingSaleServiceTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final UUID BOOKING = UUID.randomUUID();
    static final UUID HOLDER = UUID.randomUUID();
    static final UUID PAYMENT = UUID.randomUUID();
    static final HoldId HOLD = HoldId.newId(NOW.toEpochMilli());
    static final EventId EVENT = new EventId(UUID.randomUUID());
    static final ResourceId COURT = new ResourceId(UUID.randomUUID());
    static final ProviderId ORGANIZER = new ProviderId(UUID.randomUUID());
    static final ProviderId COURT_OWNER = new ProviderId(UUID.randomUUID());
    static final SectionCode FLOOR = new SectionCode("FLOOR");
    static final SectionCode BALCONY = new SectionCode("BALCONY");
    static final Money PRICE = Money.of(new BigDecimal("100.00"), "TRY");
    static final TimeRange HOUR = new TimeRange(NOW.plusSeconds(3600), NOW.plusSeconds(7200));

    final SlotHoldCommands slots = mock(SlotHoldCommands.class);
    final QuantityHoldCommands quantities = mock(QuantityHoldCommands.class);
    final RangeHoldCommands ranges = mock(RangeHoldCommands.class);
    final EventRepository catalog = mock(EventRepository.class);
    final ResourceRepository resources = mock(ResourceRepository.class);
    final EventSlotRepository eventSlots = mock(EventSlotRepository.class);
    final EventPoolRepository pools = mock(EventPoolRepository.class);
    final ResourceOccupancy occupancy = mock(ResourceOccupancy.class);
    final SaleReleases releases = mock(SaleReleases.class);
    final Events events = new Events();
    final BookingSaleService service = new BookingSaleService(
            slots,
            quantities,
            ranges,
            catalog,
            resources,
            eventSlots,
            pools,
            occupancy,
            releases,
            events,
            Clock.fixed(NOW, ZoneOffset.UTC),
            TransactionOperations.withoutTransaction());

    final SlotId a = new SlotId(UUID.randomUUID());
    final SlotId b = new SlotId(UUID.randomUUID());
    final SlotId c = new SlotId(UUID.randomUUID());

    final Event event = mock(Event.class);

    @BeforeEach
    void catalog() {
        when(event.providerId()).thenReturn(ORGANIZER);
        when(event.startsAt()).thenReturn(NOW.plusSeconds(86_400));
        when(catalog.findById(EVENT)).thenReturn(Optional.of(event));
        Resource court = mock(Resource.class);
        when(court.ownerId()).thenReturn(COURT_OWNER);
        when(resources.findById(COURT)).thenReturn(Optional.of(court));
        when(eventSlots.findByIds(EVENT, List.of(a, b, c), NOW))
                .thenReturn(List.of(slot(a, FLOOR), slot(b, BALCONY), slot(c, FLOOR)));
        when(slots.confirm(any(), any(), any(), any()))
                .thenReturn(
                        new SlotSale(HOLD, EVENT, HOLDER, List.of(a, b, c), PRICE, BookingSaleService.SOLD_BY, NOW));
        when(quantities.confirm(any(), any(), any(), any(), any()))
                .thenReturn(new QuantitySale(HOLD, EVENT, FLOOR, HOLDER, 4, PRICE, BookingSaleService.SOLD_BY, NOW));
        when(ranges.confirm(any(), any(), any(), any()))
                .thenReturn(new RangeSale(HOLD, COURT, HOLDER, HOUR, PRICE, BookingSaleService.SOLD_BY, NOW));
    }

    @Test
    void eachKindIsSoldWithItsOwnConfirmation() {
        BookingAllocation slot = allocation(BOOKING, new Target.Slot(EVENT));
        BookingAllocation quantity = allocation(UUID.randomUUID(), new Target.Quantity(EVENT, FLOOR));
        BookingAllocation range = allocation(UUID.randomUUID(), new Target.Range(COURT));
        for (BookingAllocation allocation : List.of(slot, quantity, range)) {
            service.sell(allocation, PAYMENT);
        }

        verify(slots).confirm(EVENT, HOLD, HOLDER, BookingSaleService.SOLD_BY);
        verify(quantities).confirm(EVENT, FLOOR, HOLD, HOLDER, BookingSaleService.SOLD_BY);
        verify(ranges).confirm(COURT, HOLD, HOLDER, BookingSaleService.SOLD_BY);
        assertThat(events.calls)
                .containsExactly(
                        "sold " + slot.bookingId() + " " + PAYMENT,
                        "sold " + quantity.bookingId() + " " + PAYMENT,
                        "sold " + range.bookingId() + " " + PAYMENT);
    }

    /** Sağlayıcı etkinliğin ya da kaynağın sahibi; slotlar bölüm başına sayılır. */
    @Test
    void theSaleCarriesTheProviderAndWhatWasSold() {
        service.sell(allocation(BOOKING, new Target.Slot(EVENT)), PAYMENT);
        service.sell(allocation(UUID.randomUUID(), new Target.Quantity(EVENT, FLOOR)), PAYMENT);
        service.sell(allocation(UUID.randomUUID(), new Target.Range(COURT)), PAYMENT);

        assertThat(events.providers).containsExactly(ORGANIZER, ORGANIZER, COURT_OWNER);
        assertThat(events.units)
                .containsExactly(
                        SoldUnits.Slots.of(EVENT, Map.of(FLOOR, 2, BALCONY, 1)),
                        new SoldUnits.Quantity(EVENT, FLOOR, 4),
                        new SoldUnits.Range(COURT, HOUR));
    }

    /** Satılan slotlardan biri etkinlikte bulunamazsa satışın kaydı bozuk: olay yazılmaz, komut yeniden denenir. */
    @Test
    void aSlotMissingFromTheEventIsASystemError() {
        when(eventSlots.findByIds(EVENT, List.of(a, b, c), NOW)).thenReturn(List.of(slot(a, FLOOR)));

        assertThatThrownBy(() -> service.sell(allocation(BOOKING, new Target.Slot(EVENT)), PAYMENT))
                .isInstanceOf(SystemException.class)
                .extracting(error -> ((SystemException) error).code())
                .isEqualTo("INV-SYS-0003");
        assertThat(events.calls).isEmpty();
    }

    @Test
    void anUnknownOwnerIsASystemError() {
        when(resources.findById(COURT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sell(allocation(BOOKING, new Target.Range(COURT)), PAYMENT))
                .isInstanceOf(SystemException.class);
        when(catalog.findById(EVENT)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.sell(allocation(BOOKING, new Target.Quantity(EVENT, FLOOR)), PAYMENT))
                .isInstanceOf(SystemException.class);
        assertThat(events.calls).isEmpty();
    }

    /** Tutma düştü ya da başkasının: satılamadı, nedeniyle yayınlanır (saga iade ettirir); hata dinleyiciye dönmez. */
    @Test
    void aRejectedConfirmationIsPublished() {
        when(slots.confirm(any(), any(), any(), any()))
                .thenThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", HOLD.value()));

        service.sell(allocation(BOOKING, new Target.Slot(EVENT)), PAYMENT);

        assertThat(events.calls).containsExactly("rejected " + BOOKING + " " + PAYMENT + " INV-BUS-0012");
    }

    /** Geri alma (ADR-0094): satış türüne göre bulunur ve geri alınır, geri alınan birim ve sağlayıcıyla yayınlanır. */
    @Test
    void aCancelledSaleIsReleasedWithWhatWasSold() {
        SlotSale slotSale = new SlotSale(HOLD, EVENT, HOLDER, List.of(a, b, c), PRICE, BookingSaleService.SOLD_BY, NOW);
        when(eventSlots.findSale(HOLD)).thenReturn(Optional.of(slotSale));
        RangeSale rangeSale = new RangeSale(HOLD, COURT, HOLDER, HOUR, PRICE, BookingSaleService.SOLD_BY, NOW);
        when(occupancy.findSale(HOLD)).thenReturn(Optional.of(rangeSale));
        BookingAllocation slot = allocation(BOOKING, new Target.Slot(EVENT));
        BookingAllocation range = allocation(UUID.randomUUID(), new Target.Range(COURT));

        service.release(slot, PAYMENT, "EVENT_CANCELLED");
        service.release(range, PAYMENT, BookingSales.CUSTOMER_REASON);

        verify(eventSlots).releaseSale(slotSale, NOW);
        verify(occupancy).releaseSale(rangeSale, NOW);
        assertThat(events.calls)
                .containsExactly(
                        "released " + slot.bookingId() + " " + PAYMENT,
                        "released " + range.bookingId() + " " + PAYMENT);
        assertThat(events.providers).containsExactly(ORGANIZER, COURT_OWNER);
        assertThat(events.units)
                .containsExactly(
                        SoldUnits.Slots.of(EVENT, Map.of(FLOOR, 2, BALCONY, 1)), new SoldUnits.Range(COURT, HOUR));
    }

    /** İade kuralı: müşterinin iptali başlamış etkinlikte ya da aralıkta reddedilir; sağlayıcının iptali geri alınır. */
    @Test
    void aCustomerDoesNotReleaseAStartedSale() {
        when(pools.findSale(HOLD))
                .thenReturn(Optional.of(
                        new QuantitySale(HOLD, EVENT, FLOOR, HOLDER, 4, PRICE, BookingSaleService.SOLD_BY, NOW)));
        TimeRange started = new TimeRange(NOW.minusSeconds(600), NOW.plusSeconds(3000));
        when(occupancy.findSale(HOLD))
                .thenReturn(Optional.of(
                        new RangeSale(HOLD, COURT, HOLDER, started, PRICE, BookingSaleService.SOLD_BY, NOW)));
        when(event.startsAt()).thenReturn(NOW);
        BookingAllocation quantity = allocation(BOOKING, new Target.Quantity(EVENT, FLOOR));
        BookingAllocation range = allocation(UUID.randomUUID(), new Target.Range(COURT));

        service.release(quantity, PAYMENT, BookingSales.CUSTOMER_REASON);
        service.release(range, PAYMENT, BookingSales.CUSTOMER_REASON);
        service.release(range, PAYMENT, "RESOURCE_CLOSED");

        assertThat(events.calls)
                .containsExactly(
                        "release-rejected " + BOOKING + " " + PAYMENT + " INV-BUS-0021",
                        "release-rejected " + range.bookingId() + " " + PAYMENT + " INV-BUS-0021",
                        "released " + range.bookingId() + " " + PAYMENT);
        verify(pools, never()).releaseSale(any(), any());
    }

    /** Satış yok (tutma hiç satılmamış): geri alınamaz, rezervasyon onaylı kalır. */
    @Test
    void aMissingSaleIsNotReleased() {
        when(eventSlots.findSale(HOLD)).thenReturn(Optional.empty());

        service.release(allocation(BOOKING, new Target.Slot(EVENT)), PAYMENT, "EVENT_CANCELLED");

        assertThat(events.calls).containsExactly("release-rejected " + BOOKING + " " + PAYMENT + " INV-BUS-0022");
    }

    /** Tekrar gelen komut: satış çoktan geri alınmış, RELEASED birimsiz yeniden yayınlanır, depoya dokunulmaz. */
    @Test
    void aRepeatedReleaseRepublishesWithoutUnits() {
        when(releases.releasedAt(HOLD)).thenReturn(Optional.of(NOW.minusSeconds(60)));

        service.release(allocation(BOOKING, new Target.Range(COURT)), PAYMENT, BookingSales.CUSTOMER_REASON);

        assertThat(events.calls).containsExactly("released " + BOOKING + " " + PAYMENT);
        assertThat(events.providers).containsExactly(COURT_OWNER);
        assertThat(events.units).containsExactly((SoldUnits) null);
        verify(occupancy, never()).findSale(any());
    }

    private static BookingAllocation allocation(UUID booking, Target target) {
        return new BookingAllocation(booking, HOLDER, HOLD, target);
    }

    private static EventSlot slot(SlotId id, SectionCode section) {
        return new EventSlot(id, section, "A", 1, SlotStatus.HELD);
    }

    static class Events implements SaleEvents {

        final List<String> calls = new ArrayList<>();
        final List<ProviderId> providers = new ArrayList<>();
        final List<@Nullable SoldUnits> units = new ArrayList<>();

        @Override
        public void sold(
                BookingAllocation allocation,
                ProviderId provider,
                SoldUnits units,
                UUID paymentId,
                Instant occurredAt) {
            calls.add("sold " + allocation.bookingId() + " " + paymentId);
            providers.add(provider);
            this.units.add(units);
        }

        @Override
        public void rejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt) {
            calls.add("rejected " + allocation.bookingId() + " " + paymentId + " " + rejection);
        }

        @Override
        public void released(
                BookingAllocation allocation,
                ProviderId provider,
                @Nullable SoldUnits units,
                UUID paymentId,
                Instant occurredAt) {
            calls.add("released " + allocation.bookingId() + " " + paymentId);
            providers.add(provider);
            this.units.add(units);
        }

        @Override
        public void releaseRejected(
                BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt) {
            calls.add("release-rejected " + allocation.bookingId() + " " + paymentId + " " + rejection);
        }
    }
}
