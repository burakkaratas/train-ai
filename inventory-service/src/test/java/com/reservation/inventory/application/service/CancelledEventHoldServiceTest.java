package com.reservation.inventory.application.service;

import static com.reservation.inventory.application.service.EventServiceTest.ANY;
import static com.reservation.inventory.application.service.EventServiceTest.AYSE;
import static com.reservation.inventory.application.service.EventServiceTest.NOW;
import static com.reservation.inventory.application.service.EventServiceTest.ORHAN;
import static com.reservation.inventory.application.service.EventServiceTest.price;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.service.SlotHoldServiceTest.MovableClock;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventCancelled;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotRow;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * İptal edilen etkinliğin Redis'teki tutmaları (ADR-0043): olay yayınlanır, temizlik use case'i iki depodan da siler.
 * Dinleyicinin işlemden sonra çalıştığı: {@code EventCancellationIT}.
 */
class CancelledEventHoldServiceTest {

    static final Duration TTL = Duration.ofMinutes(10);
    static final SectionCode A = new SectionCode("A");
    static final SectionCode SAHA = new SectionCode("SAHA");

    final MovableClock clock = new MovableClock(NOW);
    final InMemoryResourceRepository resources = new InMemoryResourceRepository();
    final InMemoryEventRepository events = new InMemoryEventRepository();
    final InMemoryResourceOccupancy occupancy = new InMemoryResourceOccupancy(events);
    final InMemoryEventSlotRepository eventSlots = new InMemoryEventSlotRepository(resources);
    final InMemoryEventPoolRepository pools = new InMemoryEventPoolRepository(resources);
    final InMemorySlotHoldStore slotStore = new InMemorySlotHoldStore(clock);
    final InMemoryQuantityHoldStore quantityStore = new InMemoryQuantityHoldStore(clock);
    final List<Object> applicationEvents = new ArrayList<>();
    final EventService eventService = new EventService(
            events,
            resources,
            eventSlots,
            pools,
            occupancy,
            slotStore,
            applicationEvents::add,
            new RecordingCatalogEvents(),
            clock);
    final HoldProperties properties = new HoldProperties(TTL, Duration.ofMinutes(5), 20);
    final MemberHolds members =
            new MemberHolds(new InMemoryMembershipRepository(), new InMemoryHoldQuota(clock), properties);
    final HoldMetrics metrics = new HoldMetrics(OpenTelemetry.noop());
    final SlotHoldService slotHolds =
            new SlotHoldService(events, eventSlots, slotStore, clock, properties, metrics, members);
    final QuantityHoldService quantityHolds =
            new QuantityHoldService(events, pools, quantityStore, clock, properties, metrics, members);
    final CancelledEventHoldService service = new CancelledEventHoldService(events, slotStore, quantityStore);

    Event cancelled;
    Event other;

    /** İki yayınlanmış etkinlik, ikisinde de slot ve adet tutması; ilki iptal edilir. */
    @BeforeEach
    void twoEventsWithHolds() {
        cancelled = publishedWithHolds(NOW.plus(Duration.ofDays(10)));
        other = publishedWithHolds(NOW.plus(Duration.ofDays(20)));
        eventService.cancel(cancelled.id(), ANY, ORHAN);
    }

    @Test
    void theCancelledEventsHoldsAreReleasedInBothStores() {
        assertThat(applicationEvents).containsExactly(new EventCancelled(cancelled.id()));

        service.release(cancelled.id());

        assertThat(heldSlots(cancelled)).isEmpty();
        assertThat(quantityStore.held(cancelled.id(), SAHA)).isEqualTo(OptionalInt.of(0));
        // Başka etkinliğin tutmalarına dokunulmaz.
        assertThat(heldSlots(other)).hasSize(2);
        assertThat(quantityStore.held(other.id(), SAHA)).isEqualTo(OptionalInt.of(3));
    }

    /** Port olaydan başka bir yerden de çağrılabilir: yayındaki etkinliğin tutmaları kalır. */
    @Test
    void aPublishedEventsHoldsStay() {
        service.release(other.id());

        assertThat(heldSlots(other)).hasSize(2);
        assertThat(quantityStore.held(other.id(), SAHA)).isEqualTo(OptionalInt.of(3));
    }

    @Test
    void anUnknownEventIsIgnored() {
        assertThatCode(() -> service.release(EventId.newId(0))).doesNotThrowAnyException();
    }

    /** Redis'e ulaşılamıyor: hata yok, tutmalar süreleri dolunca kalkar. */
    @Test
    void anUnreachableStoreIsNotAnError() {
        slotStore.down();
        quantityStore.down();

        assertThatCode(() -> service.release(cancelled.id())).doesNotThrowAnyException();

        slotStore.up();
        quantityStore.up();
        assertThat(heldSlots(cancelled)).hasSize(2);
    }

    private Event publishedWithHolds(Instant startsAt) {
        var resource = new ResourceService(resources, occupancy, new RecordingCatalogEvents(), clock)
                .define(
                        new DefineResourceCommand(
                                "Arena",
                                List.of(new Section(A, List.of(new SlotRow("1", 3))), Section.standing(SAHA, 5)),
                                Duration.ZERO,
                                null),
                        ORHAN);
        Event event = eventService.create(
                new CreateEventCommand(
                        "Konser",
                        resource.id(),
                        startsAt,
                        startsAt.plus(Duration.ofHours(2)),
                        List.of(price("A"), price("SAHA"))),
                ORHAN);
        eventService.publish(event.id(), ANY, ORHAN);
        slotHolds.hold(event.id(), slotsOf(event).subList(0, 2), AYSE);
        quantityHolds.hold(event.id(), SAHA, 3, AYSE);
        return event;
    }

    private List<SlotId> slotsOf(Event event) {
        return eventSlots.findBySection(event.id(), A, clock.instant()).stream()
                .map(EventSlot::id)
                .toList();
    }

    private Set<SlotId> heldSlots(Event event) {
        return slotStore.heldAmong(event.id(), slotsOf(event)).orElseThrow();
    }
}
