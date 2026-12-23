package com.reservation.reporting.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.reporting.application.port.out.AnalyticsReadModel;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.EventOccupancy;
import com.reservation.reporting.domain.Funnel;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import com.reservation.reporting.domain.ResourceOccupancy;
import com.reservation.reporting.domain.RevenueReport;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Toplu raporlar (ADR-0083): kapsam ve aralık okuma modeline olduğu gibi; olmayan etkinlik 404. */
class AnalyticsReportServiceTest {

    static final ReportScope SCOPE = new ReportScope.Provider(UUID.randomUUID());
    static final DayRange DAYS = new DayRange(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-08"));
    static final Instant AS_OF = Instant.parse("2026-12-23T10:00:00Z");
    static final UUID EVENT = UUID.randomUUID();

    final List<String> calls = new ArrayList<>();
    final RevenueReport revenue = new RevenueReport(
            List.of(new RevenueReport.Day(DAYS.from(), "TRY", new BigDecimal("480.00"), 1, 0)), AS_OF);
    final EventOccupancy occupancy = new EventOccupancy(
            EVENT, UUID.randomUUID(), AS_OF, List.of(new EventOccupancy.Section("A", true, 3, 2)), AS_OF);
    final Funnel funnel = new Funnel(Map.of(BookingStatus.CONFIRMED, 1L), AS_OF);

    final AnalyticsReadModel readModel = new AnalyticsReadModel() {
        @Override
        public RevenueReport revenue(ReportScope scope, DayRange days) {
            calls.add("revenue " + scope + " " + days);
            return revenue;
        }

        @Override
        public Optional<EventOccupancy> eventOccupancy(ReportScope scope, UUID eventId) {
            calls.add("event " + scope + " " + eventId);
            return eventId.equals(EVENT) ? Optional.of(occupancy) : Optional.empty();
        }

        @Override
        public ResourceOccupancy resourceOccupancy(ReportScope scope, UUID resourceId, ReportPeriod period) {
            calls.add("resource " + scope + " " + resourceId);
            return new ResourceOccupancy(resourceId, period, 30, 60, AS_OF);
        }

        @Override
        public Funnel funnel(ReportScope scope, DayRange days) {
            calls.add("funnel " + scope + " " + days);
            return funnel;
        }
    };

    final RecordingReportCache cache = new RecordingReportCache();
    final AnalyticsReportService service = new AnalyticsReportService(readModel, cache);

    @Test
    void reportsComeFromTheReadModelWithTheScope() {
        UUID resource = UUID.randomUUID();
        ReportPeriod period = new ReportPeriod(AS_OF, AS_OF.plusSeconds(3600));

        assertThat(service.revenue(SCOPE, DAYS)).isSameAs(revenue);
        assertThat(service.eventOccupancy(SCOPE, EVENT)).isSameAs(occupancy);
        assertThat(service.resourceOccupancy(SCOPE, resource, period).bookedMinutes())
                .isEqualTo(30);
        assertThat(service.funnel(SCOPE, DAYS)).isSameAs(funnel);
        assertThat(calls)
                .containsExactly(
                        "revenue " + SCOPE + " " + DAYS,
                        "event " + SCOPE + " " + EVENT,
                        "resource " + SCOPE + " " + resource,
                        "funnel " + SCOPE + " " + DAYS);
    }

    /** Her rapor önbellekten (ADR-0085): anahtar raporun adı, kapsam ve raporu belirleyen bütün parametreler. */
    @Test
    void everyReportIsCachedUnderItsScopeAndParameters() {
        UUID resource = UUID.randomUUID();
        ReportPeriod period = new ReportPeriod(AS_OF, AS_OF.plusSeconds(3600));

        service.revenue(SCOPE, DAYS);
        service.eventOccupancy(SCOPE, EVENT);
        service.resourceOccupancy(SCOPE, resource, period);
        service.funnel(SCOPE, DAYS);

        Map<String, @Nullable Object> days = Map.of("from", DAYS.from(), "to", DAYS.to());
        assertThat(cache.requests)
                .containsExactly(
                        new RecordingReportCache.Request(SCOPE, "revenue", days),
                        new RecordingReportCache.Request(SCOPE, "occupancy-event", Map.of("event", EVENT)),
                        new RecordingReportCache.Request(
                                SCOPE,
                                "occupancy-resource",
                                Map.of("resource", resource, "from", period.from(), "to", period.to())),
                        new RecordingReportCache.Request(SCOPE, "funnel", days));
    }

    /** Kapsamda yok, yayınlanmamış ya da görünüm henüz yenilenmedi: ayırt edilmez, hepsi 404. */
    @Test
    void anEventOutsideTheReportIsNotFound() {
        UUID other = UUID.randomUUID();

        assertThatThrownBy(() -> service.eventOccupancy(SCOPE, other))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.NOT_FOUND);
                    assertThat(e.code()).isEqualTo("RPT-BUS-0002");
                    assertThat(e.args()).containsExactly(other);
                });
    }
}
