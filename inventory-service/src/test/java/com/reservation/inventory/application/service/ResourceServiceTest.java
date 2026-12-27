package com.reservation.inventory.application.service;

import static com.reservation.inventory.application.service.EventServiceTest.AYSE;
import static com.reservation.inventory.application.service.EventServiceTest.NOW;
import static com.reservation.inventory.application.service.EventServiceTest.ORHAN;
import static com.reservation.inventory.application.service.EventServiceTest.ZEYNEP;
import static com.reservation.inventory.application.service.EventServiceTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.port.in.ResourceQueries.ResourcePage;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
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
import com.reservation.platform.error.BusinessException.Reason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Kaynak use case'leri: tanımla ve oku (ADR-0031), kapat (ADR-0094). */
class ResourceServiceTest {

    /** Kiralık kort: bölümsüz kaynak kiralanabilir olmalı. */
    static final RentalTerms RENTAL = new RentalTerms(
            Money.of(BigDecimal.TEN, "TRY"), Duration.ofMinutes(30), Duration.ofMinutes(30), Duration.ofHours(8));

    private final RecordingCatalogEvents catalog = new RecordingCatalogEvents();
    private final InMemoryResourceOccupancy occupancy = new InMemoryResourceOccupancy(new InMemoryEventRepository());
    private final ResourceService service =
            new ResourceService(new InMemoryResourceRepository(), occupancy, catalog, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aDefinedResourceIsStoredAndOwnedByItsCreator() {
        Resource defined = service.define(
                new DefineResourceCommand(
                        "Kaynak",
                        List.of(new Section(new SectionCode("A"), List.of(new SlotRow("1", 10)))),
                        Duration.ofMinutes(45),
                        null),
                ORHAN);

        assertThat(service.get(defined.id())).isEqualTo(defined);
        assertThat(defined.ownerId()).isEqualTo(ORHAN.asProvider());
        assertThat(defined.id().value().version()).isEqualTo(7);
        assertThat(defined.turnover()).isEqualTo(Duration.ofMinutes(45));
        assertThat(catalog.calls).containsExactly("DEFINED " + defined.id().value());
    }

    /** Keşfet (ADR-0097): açık kaynaklar imleçle sayfa sayfa; bir fazla okuma son sayfada imleç vermez. */
    @Test
    void listIsPagedWithCursorAndSkipsClosedResources() {
        Resource first = define("Kaynak 1", null);
        Resource second = define("Kaynak 2", null);
        Resource third = define("Kaynak 3", null);
        Resource closed = define("Kapalı", null);
        service.close(closed.id(), ORHAN);

        ResourcePage page = service.list(null, 2, false);
        ResourcePage last = service.list(page.next(), 2, false);

        // Sıra değil küme: sabit saatte kimlikler aynı milisaniyede üretilir, UUID v7 sırayı rastgele bitlere bırakır.
        assertThat(page.items()).hasSize(2);
        assertThat(page.next()).isEqualTo(page.items().getLast().id());
        assertThat(last.items()).hasSize(1);
        assertThat(last.next()).isNull();
        assertThat(List.of(page.items(), last.items()).stream().flatMap(List::stream))
                .containsExactlyInAnyOrder(first, second, third)
                .doesNotContain(closed);
    }

    @Test
    void listCanBeLimitedToDirectlyRentableResources() {
        define("Salon", null);
        Resource court = define("Kort", RENTAL);

        assertThat(service.list(null, 10, true).items()).containsExactly(court);
        assertThat(service.list(null, 10, false).items()).hasSize(2);
    }

    /** ADR-0098: kendi kaynakları, kapatılmış olan da; başkasınınki yok. */
    @Test
    void ownedListKeepsClosedResourcesAndSkipsForeignOnes() {
        Resource hall = define("Salon", null);
        Resource court = define("Kort", RENTAL);
        Resource closed = service.close(define("Kapalı", null).id(), ORHAN);
        Resource zeyneps =
                service.define(new DefineResourceCommand("Zeynep", List.of(), Duration.ZERO, RENTAL), ZEYNEP);

        assertThat(service.listOwned(null, 10, false, ORHAN).items()).containsExactlyInAnyOrder(hall, court, closed);
        assertThat(service.listOwned(null, 10, true, ORHAN).items()).containsExactly(court);
        assertThat(service.listOwned(null, 10, false, ZEYNEP).items()).containsExactly(zeyneps);

        ResourcePage first = service.listOwned(null, 2, false, ORHAN);
        ResourcePage last = service.listOwned(first.next(), 2, false, ORHAN);
        assertThat(first.items()).hasSize(2);
        assertThat(last.items()).hasSize(1).doesNotContainAnyElementsOf(first.items());
        assertThat(last.next()).isNull();
    }

    private Resource define(String name, @Nullable RentalTerms rental) {
        List<Section> sections =
                rental == null ? List.of(new Section(new SectionCode("A"), List.of(new SlotRow("1", 10)))) : List.of();
        return service.define(new DefineResourceCommand(name, sections, Duration.ZERO, rental), ORHAN);
    }

    @Test
    void anUnknownResourceIsNotFound() {
        assertRejected(() -> service.get(new ResourceId(UUID.randomUUID())), Reason.NOT_FOUND, "INV-BUS-0006");
    }

    /** Kapatma (ADR-0094): kaynak kapanır, açık aralık tutmaları bırakılır, satılan kalır, katalog olayı yazılır. */
    @Test
    void aClosedResourceReleasesItsOpenHoldsAndKeepsItsSales() {
        Resource court = service.define(new DefineResourceCommand("Kort", List.of(), Duration.ZERO, RENTAL), ORHAN);
        TimeRange sold = new TimeRange(NOW.plusSeconds(3600), NOW.plusSeconds(7200));
        TimeRange open = new TimeRange(NOW.plusSeconds(7200), NOW.plusSeconds(10_800));
        Money price = Money.of(BigDecimal.TEN, "TRY");
        RangeHold soldHold =
                new RangeHold(HoldId.newId(1), court.id(), ZEYNEP.userId(), sold, price, NOW.plusSeconds(600));
        RangeHold openHold =
                new RangeHold(HoldId.newId(2), court.id(), AYSE.userId(), open, price, NOW.plusSeconds(600));
        occupancy.hold(soldHold, sold, NOW);
        occupancy.hold(openHold, open, NOW);
        occupancy.sell(new RangeSale(soldHold.id(), court.id(), ZEYNEP.userId(), sold, price, "x", NOW), NOW);

        Resource closed = service.close(court.id(), ORHAN);

        assertThat(closed.closedAt()).isEqualTo(NOW);
        assertThat(service.get(court.id())).isEqualTo(closed);
        assertThat(occupancy.findHold(court.id(), openHold.id(), NOW)).isEmpty();
        assertThat(occupancy.findSale(soldHold.id())).isPresent();
        assertThat(catalog.calls)
                .containsExactly(
                        "DEFINED " + court.id().value(), "CLOSED " + court.id().value());
        assertRejected(() -> service.close(court.id(), ORHAN), Reason.CONFLICT, "INV-BUS-0023");
    }

    @Test
    void onlyTheOwnerOrAnAdministratorCloses() {
        Resource court = service.define(new DefineResourceCommand("Kort", List.of(), Duration.ZERO, RENTAL), ORHAN);

        assertRejected(() -> service.close(court.id(), ZEYNEP), Reason.ACCESS_DENIED, "INV-BUS-0007");
        assertThat(service.close(court.id(), Requester.administrator(AYSE.userId()))
                        .isClosed())
                .isTrue();
        assertThat(catalog.calls).hasSize(2);
    }
}
