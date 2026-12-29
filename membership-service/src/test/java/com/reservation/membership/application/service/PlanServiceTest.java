package com.reservation.membership.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.membership.application.port.in.PlanQueries.PlanPage;
import com.reservation.membership.application.port.in.PlanQueries.VersionPage;
import com.reservation.membership.application.port.out.PlanRepository;
import com.reservation.membership.domain.Money;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.PlanVersion;
import com.reservation.membership.domain.ProviderId;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.BusinessException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class PlanServiceTest {

    /** Nanosaniyeli saat: yanıttaki an veritabanının duyarlığında (mikrosaniye) olmalı. */
    static final Instant CLOCK = Instant.parse("2026-12-29T10:00:00.123456789Z");

    static final Instant NOW = Instant.parse("2026-12-29T10:00:00.123456Z");
    static final Requester ORHAN = Requester.user(UUID.randomUUID());
    static final Requester ZEYNEP = Requester.user(UUID.randomUUID());

    final Plans plans = new Plans();
    final PlanService service = new PlanService(plans, Clock.fixed(CLOCK, ZoneOffset.UTC));

    @Test
    void theOpenedPlanIsStoredWithItsFirstVersion() {
        Plan plan = service.open("Altın", terms(100), ORHAN);

        assertThat(service.get(plan.id())).isEqualTo(plan);
        assertThat(plan.createdAt()).isEqualTo(NOW);
        assertThat(service.versions(plan.id(), null, 10).items()).containsExactly(new PlanVersion(1, terms(100), NOW));
    }

    @Test
    void thePublishedVersionIsAddedAndTheOldOneStays() {
        Plan plan = service.open("Altın", terms(100), ORHAN);

        Plan published = service.publish(plan.id(), terms(200), seen(plan), ORHAN);

        assertThat(service.get(plan.id())).isEqualTo(published);
        assertThat(service.versions(plan.id(), null, 10).items())
                .containsExactly(new PlanVersion(2, terms(200), NOW), new PlanVersion(1, terms(100), NOW));
    }

    @Test
    void aClosedPlanLeavesTheListButStaysReadable() {
        Plan plan = service.open("Altın", terms(100), ORHAN);

        Plan closed = service.close(plan.id(), seen(plan), ORHAN);

        assertThat(service.get(plan.id())).isEqualTo(closed);
        assertThat(service.list(null, null, 10).items()).isEmpty();
        assertThat(service.listOwned(null, 10, ORHAN).items()).containsExactly(closed);
    }

    /** İstemci eski hâli gördüyse hiçbir şey yazılmaz. */
    @Test
    void aStaleClientChangesNothing() {
        Plan plan = service.open("Altın", terms(100), ORHAN);
        Plan published = service.publish(plan.id(), terms(200), seen(plan), ORHAN);

        rejected(() -> service.publish(plan.id(), terms(300), seen(plan), ORHAN), "PLT-BUS-0002");
        rejected(() -> service.close(plan.id(), seen(plan), ORHAN), "PLT-BUS-0002");

        assertThat(service.get(plan.id())).isEqualTo(published);
    }

    /** Eski sürümle gelse de 404: 412, başkasının planının değiştiğini söylerdi. */
    @Test
    void someoneElsesPlanIsNotFoundWhateverTheVersion() {
        Plan plan = service.open("Altın", terms(100), ORHAN);
        ExpectedVersion stale = ExpectedVersion.oneOf(Set.of(7L));

        rejected(() -> service.publish(plan.id(), terms(1), stale, ZEYNEP), "MBR-BUS-0001");
        rejected(() -> service.close(plan.id(), ExpectedVersion.any(), ZEYNEP), "MBR-BUS-0001");

        assertThat(service.get(plan.id())).isEqualTo(plan);
    }

    @Test
    void aMissingPlanIsNotFound() {
        PlanId missing = PlanId.newId(0);

        rejected(() -> service.get(missing), "MBR-BUS-0001");
        rejected(() -> service.versions(missing, null, 10), "MBR-BUS-0001");
        rejected(() -> service.close(missing, ExpectedVersion.any(), ORHAN), "MBR-BUS-0001");
    }

    @Test
    void thePagesFollowEachOther() {
        Plan first = service.open("Bir", terms(1), ORHAN);
        Plan second = service.open("İki", terms(2), ZEYNEP);
        Plan third = service.open("Üç", terms(3), ORHAN);
        List<Plan> ordered = new ArrayList<>(List.of(first, second, third));
        ordered.sort(Comparator.comparing(plan -> plan.id().value()));

        PlanPage page = service.list(null, null, 2);
        assertThat(page.items()).containsExactlyElementsOf(ordered.subList(0, 2));
        assertThat(page.next()).isEqualTo(ordered.get(1).id());
        PlanPage last = service.list(null, page.next(), 2);
        assertThat(last.items()).containsExactly(ordered.get(2));
        assertThat(last.next()).isNull();
        // Tam dolu sayfa: sonrası yok.
        assertThat(service.list(null, null, 3).next()).isNull();
        assertThat(service.list(ZEYNEP.asProvider(), null, 5).items()).containsExactly(second);
    }

    /** Kendi listesi ters sırada; imleç bir öncekinin kaldığı yer. */
    @Test
    void theOwnPagesFollowEachOtherBackwards() {
        Plan first = service.open("Bir", terms(1), ORHAN);
        Plan second = service.open("İki", terms(2), ORHAN);
        List<Plan> newestFirst = new ArrayList<>(List.of(first, second));
        newestFirst.sort(Comparator.comparing((Plan plan) -> plan.id().value()).reversed());

        PlanPage page = service.listOwned(null, 1, ORHAN);
        assertThat(page.items()).containsExactly(newestFirst.getFirst());
        assertThat(page.next()).isEqualTo(newestFirst.getFirst().id());
        PlanPage last = service.listOwned(page.next(), 1, ORHAN);
        assertThat(last.items()).containsExactly(newestFirst.getLast());
        assertThat(last.next()).isNull();
    }

    @Test
    void theVersionsArePagedByTheirNumber() {
        Plan plan = service.open("Altın", terms(1), ORHAN);
        service.publish(plan.id(), terms(2), ExpectedVersion.any(), ORHAN);
        service.publish(plan.id(), terms(3), ExpectedVersion.any(), ORHAN);

        VersionPage page = service.versions(plan.id(), null, 2);
        assertThat(page.items()).extracting(PlanVersion::number).containsExactly(3, 2);
        assertThat(page.next()).isEqualTo(2);
        VersionPage last = service.versions(plan.id(), page.next(), 2);
        assertThat(last.items()).extracting(PlanVersion::number).containsExactly(1);
        assertThat(last.next()).isNull();
    }

    private static ExpectedVersion seen(Plan plan) {
        return ExpectedVersion.oneOf(Set.of(plan.revision()));
    }

    private static PlanTerms terms(int amount) {
        return new PlanTerms(Money.of(BigDecimal.valueOf(amount), "TRY"), 1, 10, 24, null);
    }

    private static void rejected(ThrowingCallable command, String code) {
        assertThatThrownBy(command)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    /** Bellekteki depo; sıralar gerçeğindeki gibi (planlar kimliğe, sürümler numaraya göre). */
    static final class Plans implements PlanRepository {

        final Map<UUID, Plan> byId = new TreeMap<>();
        final Map<UUID, List<PlanVersion>> versions = new TreeMap<>();

        @Override
        public void add(Plan plan) {
            addVersion(plan);
        }

        @Override
        public void addVersion(Plan plan) {
            update(plan);
            versions.computeIfAbsent(plan.id().value(), _ -> new ArrayList<>()).addFirst(plan.current());
        }

        @Override
        public void update(Plan plan) {
            byId.put(plan.id().value(), plan);
        }

        @Override
        public Optional<Plan> findById(PlanId id) {
            return Optional.ofNullable(byId.get(id.value()));
        }

        @Override
        public Optional<Plan> findForUpdate(PlanId id) {
            return findById(id);
        }

        @Override
        public List<Plan> findOpenAfter(@Nullable ProviderId provider, @Nullable PlanId after, int limit) {
            return byId.values().stream()
                    .filter(plan -> !plan.isClosed())
                    .filter(plan -> provider == null || plan.providerId().equals(provider))
                    .filter(plan -> after == null || plan.id().value().compareTo(after.value()) > 0)
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<Plan> findOwnedBefore(ProviderId provider, @Nullable PlanId before, int limit) {
            return byId.values().stream()
                    .filter(plan -> plan.providerId().equals(provider))
                    .filter(plan -> before == null || plan.id().value().compareTo(before.value()) < 0)
                    .sorted(Comparator.comparing((Plan plan) -> plan.id().value())
                            .reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<PlanVersion> findVersionsBefore(PlanId id, @Nullable Integer before, int limit) {
            return versions.getOrDefault(id.value(), List.of()).stream()
                    .filter(version -> before == null || version.number() < before)
                    .limit(limit)
                    .toList();
        }
    }
}
