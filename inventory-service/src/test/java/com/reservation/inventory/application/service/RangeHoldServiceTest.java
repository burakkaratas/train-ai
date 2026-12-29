package com.reservation.inventory.application.service;

import static com.reservation.inventory.application.service.EventServiceTest.ANY;
import static com.reservation.inventory.application.service.EventServiceTest.AYSE;
import static com.reservation.inventory.application.service.EventServiceTest.NOW;
import static com.reservation.inventory.application.service.EventServiceTest.ORHAN;
import static com.reservation.inventory.application.service.EventServiceTest.ZEYNEP;
import static com.reservation.inventory.application.service.EventServiceTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.service.SlotHoldServiceTest.MovableClock;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.HeldItems;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Occupation.Kind;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Doğrudan aralık tutması use case'i (ADR-0037): gerçek servis, bellek içi depolar, ileri alınabilen saat. Veritabanının
 * dışlama kısıtı ve aynı anda gelen istekler: {@code RangeHoldApiIT}.
 */
class RangeHoldServiceTest {

    static final Duration TTL = Duration.ofMinutes(10);
    static final Requester ADA = Requester.administrator(UUID.fromString("33333333-3333-4333-8333-333333333333"));
    static final Instant DAY = Instant.parse("2027-01-15T00:00:00Z");

    final MovableClock clock = new MovableClock(NOW);
    final InMemoryResourceRepository resources = new InMemoryResourceRepository();
    final InMemoryEventRepository events = new InMemoryEventRepository();
    final InMemoryResourceOccupancy occupancy = new InMemoryResourceOccupancy(events);
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    final HoldMetrics metrics = new HoldMetrics(openTelemetry);
    final ResourceService resourceService =
            new ResourceService(resources, occupancy, new RecordingCatalogEvents(), clock);
    final InMemoryMembershipRepository memberships = new InMemoryMembershipRepository();
    final InMemoryHoldQuota quota = new InMemoryHoldQuota(clock);
    final HoldProperties holds = new HoldProperties(TTL, Duration.ofMinutes(5), 20);
    final MemberHolds members = new MemberHolds(memberships, quota, holds);
    final RangeHoldService service = new RangeHoldService(
            resources, occupancy, clock, holds, metrics, members, TransactionOperations.withoutTransaction());
    final ExpiredHoldService purger =
            new ExpiredHoldService(occupancy, new InMemoryEventPoolRepository(resources), clock, metrics);

    /** Slotsuz oda: 30 dakikalık adım, 1-8 saat, saati 400 TRY, 15 dakika hazırlık. */
    final Resource room = resourceService.define(
            new DefineResourceCommand(
                    "Toplantı odası",
                    List.of(),
                    Duration.ofMinutes(15),
                    new RentalTerms(
                            Money.of(new BigDecimal("400"), "TRY"),
                            Duration.ofMinutes(30),
                            Duration.ofHours(1),
                            Duration.ofHours(8))),
            ORHAN);

    static TimeRange at(int fromHour, int toHour) {
        return new TimeRange(DAY.plus(Duration.ofHours(fromHour)), DAY.plus(Duration.ofHours(toHour)));
    }

    /** AYSE, ORHAN'ın üyesi; avantajı {@code validFor} kadar geçerli. */
    void join(MemberBenefits benefits, Duration validFor) {
        memberships.saveIfNewer(new Membership(
                UUID.randomUUID(),
                AYSE.userId(),
                ORHAN.asProvider(),
                1,
                benefits,
                clock.instant().plus(validFor)));
    }

    static final MemberBenefits GOLD = new MemberBenefits(10, Duration.ofDays(2), 21);

    /** Üyelik tutma ile onay arasında biter: teklif, satış ve tutma aynı tutar (ADR-0105). */
    @Test
    void theDiscountIsFixedWhenHeldEvenIfTheMembershipEnds() {
        join(GOLD, Duration.ofMinutes(1));

        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);
        clock.moveTo(NOW.plus(Duration.ofMinutes(2)));

        assertThat(hold.price()).isEqualTo(Money.of(new BigDecimal("720"), "TRY"));
        assertThat(service.quote(room.id(), hold.id(), AYSE.userId()).price()).isEqualTo(hold.price());
        assertThat(service.confirm(room.id(), hold.id(), AYSE.userId(), "saga").price())
                .isEqualTo(hold.price());
        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isZero();
    }

    @Test
    void releasingAndAnOverlapGiveTheQuotaBack() {
        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);
        assertThatThrownBy(() -> service.hold(room.id(), at(15, 17), AYSE)).isInstanceOf(BusinessException.class);
        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isOne();

        service.release(room.id(), hold.id(), AYSE);

        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isZero();
    }

    @Test
    void aMemberHoldsBeyondTheHorizon() {
        Resource limited = resourceService.define(
                new DefineResourceCommand(
                        "Kort",
                        List.of(),
                        Duration.ZERO,
                        new RentalTerms(
                                Money.of(new BigDecimal("400"), "TRY"),
                                Duration.ofMinutes(30),
                                Duration.ofHours(1),
                                Duration.ofHours(8),
                                Duration.between(NOW, at(14, 15).end()).truncatedTo(ChronoUnit.DAYS))),
                ORHAN);

        assertThatThrownBy(() -> service.hold(limited.id(), at(14, 15), AYSE))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("INV-BUS-0025"));
        join(GOLD, Duration.ofDays(30));
        assertThat(service.hold(limited.id(), at(14, 15), AYSE).range()).isEqualTo(at(14, 15));
    }

    @Test
    void aHoldOccupiesTheResourceAndShowsInTheSchedule() {
        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);

        assertThat(hold.price()).isEqualTo(Money.of(new BigDecimal("800"), "TRY"));
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(TTL));
        assertThat(hold.id().value().version()).isEqualTo(7);
        assertThat(resourceService.schedule(room.id(), DAY, DAY.plus(Duration.ofDays(1))))
                .extracting(
                        o -> o.kind(),
                        o -> o.eventId(),
                        o -> o.booked(),
                        o -> o.occupied().end())
                .containsExactly(
                        tuple(Kind.HOLD, null, at(14, 16), at(14, 16).end().plus(Duration.ofMinutes(15))));
    }

    /** Hazırlık süresi kesişmeye dahil: 16:00'da biten tutmadan sonra oda 16:15'te boşalır, 16:30'dan başlayan aralık serbest. */
    @Test
    void overlappingHoldsConflictIncludingTheTurnover() {
        service.hold(room.id(), at(14, 16), AYSE);

        assertRejected(() -> service.hold(room.id(), at(15, 17), ZEYNEP), Reason.CONFLICT, "INV-BUS-0013");
        assertRejected(() -> service.hold(room.id(), at(16, 17), ZEYNEP), Reason.CONFLICT, "INV-BUS-0013");
        service.hold(
                room.id(),
                new TimeRange(DAY.plus(Duration.ofMinutes(16 * 60 + 30)), DAY.plus(Duration.ofMinutes(17 * 60 + 30))),
                ZEYNEP);
    }

    /** Süresi geçen tutma aralığı kapatmaz; yeni tutma alır, programda görünmez, temizlik onu siler. */
    @Test
    void anExpiredHoldFreesTheRange() {
        RangeHold first = service.hold(room.id(), at(14, 16), AYSE);
        clock.moveTo(first.expiresAt());

        assertThat(resourceService.schedule(room.id(), DAY, DAY.plus(Duration.ofDays(1))))
                .isEmpty();
        assertThat(purger.purge()).isEqualTo(1);
        assertThat(purger.purge()).isZero();

        RangeHold second = service.hold(room.id(), at(14, 16), ZEYNEP);
        assertThat(second.holderId()).isEqualTo(ZEYNEP.userId());
    }

    @Test
    void theHolderOrAnAdministratorReleasesOthersSeeNothing() {
        RangeHold mine = service.hold(room.id(), at(9, 10), AYSE);
        RangeHold other = service.hold(room.id(), at(11, 12), AYSE);

        assertRejected(() -> service.release(room.id(), mine.id(), ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0012");
        service.release(room.id(), mine.id(), AYSE);
        service.release(room.id(), other.id(), ADA);
        assertRejected(() -> service.release(room.id(), mine.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");

        service.hold(room.id(), at(9, 10), ZEYNEP);
    }

    @Test
    void anExpiredOrForeignHoldIsNotFound() {
        RangeHold hold = service.hold(room.id(), at(9, 10), AYSE);
        Resource otherRoom = resourceService.define(
                new DefineResourceCommand("Diğer oda", List.of(), Duration.ZERO, room.rental()), ORHAN);

        assertRejected(() -> service.release(otherRoom.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
        clock.moveTo(hold.expiresAt());
        assertRejected(() -> service.release(room.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
        assertRejected(() -> service.release(room.id(), HoldId.newId(0), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
    }

    @Test
    void anUnknownOrNonRentableResourceIsRejected() {
        assertRejected(
                () -> service.hold(new ResourceId(UUID.randomUUID()), at(9, 10), AYSE),
                Reason.NOT_FOUND,
                "INV-BUS-0006");
        assertRejected(
                () -> service.release(new ResourceId(UUID.randomUUID()), HoldId.newId(0), AYSE),
                Reason.NOT_FOUND,
                "INV-BUS-0006");
        Resource hall = resourceService.define(
                new DefineResourceCommand(
                        "Salon",
                        List.of(new Section(new SectionCode("A"), List.of(new SlotRow("1", 10)))),
                        Duration.ZERO,
                        null),
                ORHAN);
        assertRejected(() -> service.hold(hall.id(), at(9, 10), AYSE), Reason.CONFLICT, "INV-BUS-0014");
    }

    /** Etkinlik ile tutma aynı kuralın içinde: kiralanabilir, slotlu bir kaynakta yayınlanmış etkinlik tutmayı engeller. */
    @Test
    void anEventAndAHoldDoNotOverlap() {
        EventService eventService = new EventService(
                events,
                resources,
                new InMemoryEventSlotRepository(resources),
                new InMemoryEventPoolRepository(resources),
                occupancy,
                new InMemorySlotHoldStore(clock),
                event -> {},
                new RecordingCatalogEvents(),
                clock);
        Resource studio = resourceService.define(
                new DefineResourceCommand(
                        "Stüdyo",
                        List.of(new Section(new SectionCode("A"), List.of(new SlotRow("1", 10)))),
                        Duration.ZERO,
                        room.rental()),
                ORHAN);
        Event event = eventService.create(
                new CreateEventCommand(
                        "Atölye",
                        studio.id(),
                        at(14, 16).start(),
                        at(14, 16).end(),
                        List.of(EventServiceTest.price("A"))),
                ORHAN);
        eventService.publish(event.id(), ANY, ORHAN);

        assertRejected(() -> service.hold(studio.id(), at(15, 16), AYSE), Reason.CONFLICT, "INV-BUS-0013");
        service.hold(studio.id(), at(16, 17), AYSE);
    }
    /** Satış onayı (ADR-0042): aralığın süresi kalkar, programda SOLD görünür, süre dolumu ve temizlik onu silmez. */
    @Test
    void aSoldRangeStaysOccupied() {
        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);

        RangeSale sale = service.confirm(room.id(), hold.id(), AYSE.userId(), "booking-service");
        clock.moveTo(NOW.plus(TTL).plus(TTL));
        purger.purge();

        assertThat(sale.price()).isEqualTo(hold.price());
        assertThat(sale.range()).isEqualTo(at(14, 16));
        assertThat(resourceService.schedule(room.id(), DAY, DAY.plus(Duration.ofDays(1))))
                .extracting(o -> o.kind(), o -> o.booked())
                .containsExactly(tuple(Kind.SOLD, at(14, 16)));
        assertRejected(() -> service.hold(room.id(), at(15, 17), ZEYNEP), Reason.CONFLICT, "INV-BUS-0013");
        assertRejected(() -> service.release(room.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
    }

    @Test
    void aRepeatedRangeConfirmationReturnsTheSameSale() {
        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);
        RangeSale first = service.confirm(room.id(), hold.id(), AYSE.userId(), "booking-service");

        assertThat(service.confirm(room.id(), hold.id(), AYSE.userId(), "booking-service"))
                .isEqualTo(first);
    }

    @Test
    void onlyTheHoldersLiveRangeHoldIsSoldUnderItsResource() {
        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);
        Resource other = resourceService.define(
                new DefineResourceCommand("Stüdyo", List.of(), Duration.ZERO, room.rental()), ORHAN);

        assertRejected(
                () -> service.confirm(room.id(), hold.id(), ZEYNEP.userId(), "booking-service"),
                Reason.NOT_FOUND,
                "INV-BUS-0012");
        // 404 yetmez: başkasının onayı satışı yazıp sonra "yok" dese de aynı hata döner.
        assertThat(occupancy.findSale(hold.id())).isEmpty();
        assertRejected(
                () -> service.confirm(other.id(), hold.id(), AYSE.userId(), "booking-service"),
                Reason.NOT_FOUND,
                "INV-BUS-0012");
        service.confirm(room.id(), hold.id(), AYSE.userId(), "booking-service");
        assertRejected(
                () -> service.confirm(room.id(), hold.id(), ZEYNEP.userId(), "booking-service"),
                Reason.NOT_FOUND,
                "INV-BUS-0012");
        assertRejected(
                () -> service.confirm(other.id(), hold.id(), AYSE.userId(), "booking-service"),
                Reason.NOT_FOUND,
                "INV-BUS-0012");
    }

    @Test
    void anExpiredRangeHoldIsNotSold() {
        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);
        clock.moveTo(NOW.plus(TTL));

        assertRejected(
                () -> service.confirm(room.id(), hold.id(), AYSE.userId(), "booking-service"),
                Reason.NOT_FOUND,
                "INV-BUS-0012");
        assertRejected(
                () -> service.confirm(new ResourceId(UUID.randomUUID()), hold.id(), AYSE.userId(), "booking-service"),
                Reason.NOT_FOUND,
                "INV-BUS-0006");
    }

    /** Teklif (ADR-0046): tutmanın fiyatı, yazmadan; başkasının, süresi dolmuş ve satılmış tutma "yok". */
    @Test
    void aRangeHoldIsQuotedAtItsPrice() {
        RangeHold hold = service.hold(room.id(), at(14, 16), AYSE);
        RangeHold expiring = service.hold(room.id(), at(18, 19), AYSE);

        assertThat(service.quote(room.id(), hold.id(), AYSE.userId()))
                .isEqualTo(new HoldQuote(
                        hold.id(),
                        AYSE.userId(),
                        ORHAN.asProvider(),
                        hold.price(),
                        hold.expiresAt(),
                        new HeldItems.Range(at(14, 16))));
        assertThat(occupancy.findSale(hold.id())).isEmpty();
        assertRejected(() -> service.quote(room.id(), hold.id(), ZEYNEP.userId()), Reason.NOT_FOUND, "INV-BUS-0012");
        assertRejected(
                () -> service.quote(new ResourceId(UUID.randomUUID()), hold.id(), AYSE.userId()),
                Reason.NOT_FOUND,
                "INV-BUS-0006");
        service.confirm(room.id(), hold.id(), AYSE.userId(), "booking-service");
        assertRejected(() -> service.quote(room.id(), hold.id(), AYSE.userId()), Reason.NOT_FOUND, "INV-BUS-0012");
        clock.moveTo(NOW.plus(TTL));
        assertRejected(() -> service.quote(room.id(), expiring.id(), AYSE.userId()), Reason.NOT_FOUND, "INV-BUS-0012");
    }
    /** İş sayacı (ADR-0061): tür range; açılan, bırakılan, satılan, süresi dolan. */
    @Test
    void holdsAreCountedByOutcome() {
        RangeHold released = service.hold(room.id(), at(8, 9), AYSE);
        service.release(room.id(), released.id(), AYSE);
        RangeHold sold = service.hold(room.id(), at(10, 11), AYSE);
        service.confirm(room.id(), sold.id(), AYSE.userId(), "booking-service");
        RangeHold expiring = service.hold(room.id(), at(12, 13), AYSE);
        clock.moveTo(expiring.expiresAt());
        assertThat(purger.purge()).isOne();

        assertThat(counted("range", "created")).isEqualTo(3);
        assertThat(counted("range", "released")).isEqualTo(1);
        assertThat(counted("range", "confirmed")).isEqualTo(1);
        assertThat(counted("range", "expired")).isEqualTo(1);
    }

    long counted(String kind, String outcome) {
        Attributes expected = Attributes.of(HoldMetrics.KIND, kind, HoldMetrics.OUTCOME, outcome);
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(HoldMetrics.INSTRUMENT))
                .flatMap(metric -> metric.getLongSumData().getPoints().stream())
                .filter(point -> point.getAttributes().equals(expected))
                .mapToLong(point -> point.getValue())
                .sum();
    }
}
