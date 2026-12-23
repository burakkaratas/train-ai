package com.reservation.reporting.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.reporting.application.port.out.BookingReadModel;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingCursor;
import com.reservation.reporting.domain.BookingPage;
import com.reservation.reporting.domain.BookingQuery;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BookingReportServiceTest {

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant AS_OF = Instant.parse("2026-12-23T10:00:00Z");
    private static final ReportScope SCOPE = new ReportScope.Provider(UUID.randomUUID());
    private static final BookingQuery QUERY =
            new BookingQuery(new ReportPeriod(START, START.plusSeconds(86_400)), BookingStatus.CONFIRMED);

    private final List<Call> calls = new ArrayList<>();
    private final RecordingReportCache cache = new RecordingReportCache();

    record Call(
            ReportScope scope, BookingQuery query, @Nullable BookingCursor after, int limit) {}

    private BookingReportService serviceReturning(int available) {
        BookingReadModel readModel = (scope, query, after, limit) -> {
            calls.add(new Call(scope, query, after, limit));
            return new BookingReadModel.Slice(
                    IntStream.range(0, Math.min(available, limit))
                            .mapToObj(BookingReportServiceTest::row)
                            .toList(),
                    AS_OF);
        };
        return new BookingReportService(readModel, cache);
    }

    @Test
    void asksOneRowMoreThanThePageAndPassesTheQueryThrough() {
        BookingCursor after = new BookingCursor(START, UUID.randomUUID());

        serviceReturning(0).bookings(SCOPE, QUERY, after, 20);

        assertThat(calls).containsExactly(new Call(SCOPE, QUERY, after, 21));
    }

    /** Sayfa önbellekten (ADR-0085): süzgeç, imleç ve boy anahtarda; imleç istemcinin gördüğü biçimde. */
    @Test
    void thePageIsCachedUnderItsScopeFilterCursorAndSize() {
        BookingCursor after = new BookingCursor(START, UUID.randomUUID());

        serviceReturning(0).bookings(SCOPE, QUERY, after, 20);
        serviceReturning(0).bookings(SCOPE, new BookingQuery(QUERY.period(), null), null, 50);

        Map<String, @Nullable Object> first = new HashMap<>();
        first.put("from", QUERY.period().from());
        first.put("to", QUERY.period().to());
        first.put("status", BookingStatus.CONFIRMED);
        first.put("after", after.encode());
        first.put("size", 20);
        Map<String, @Nullable Object> second = new HashMap<>(first);
        second.put("status", null);
        second.put("after", null);
        second.put("size", 50);
        assertThat(cache.requests)
                .containsExactly(
                        new RecordingReportCache.Request(SCOPE, "bookings", new TreeMap<>(first)),
                        new RecordingReportCache.Request(SCOPE, "bookings", new TreeMap<>(second)));
    }

    @Test
    void aShortPageIsTheLastOne() {
        BookingPage page = serviceReturning(3).bookings(SCOPE, QUERY, null, 20);

        assertThat(page.items()).hasSize(3);
        assertThat(page.next()).isNull();
        assertThat(page.asOf()).isEqualTo(AS_OF);
    }

    @Test
    void aFullPageWithoutMoreRowsIsTheLastOne() {
        BookingPage page = serviceReturning(20).bookings(SCOPE, QUERY, null, 20);

        assertThat(page.items()).hasSize(20);
        assertThat(page.next()).isNull();
    }

    @Test
    void anExtraRowMeansAnotherPageFromTheLastRowOfThisOne() {
        BookingPage page = serviceReturning(50).bookings(SCOPE, QUERY, null, 20);

        assertThat(page.items()).hasSize(20).last().isEqualTo(row(19));
        assertThat(page.next()).isEqualTo(row(19).cursor());
        assertThat(page.asOf()).isEqualTo(AS_OF);
    }

    private static BookingRow row(int index) {
        Instant created = START.plusSeconds(index);
        return new BookingRow(
                new UUID(0, index),
                UUID.fromString("00000000-0000-0000-0000-00000000000a"),
                BookingStatus.CONFIRMED,
                AllocationKind.SLOT,
                new UUID(1, 1),
                null,
                null,
                new BigDecimal("750.00"),
                "TRY",
                created,
                created.plusSeconds(600),
                created.plusSeconds(60));
    }
}
