package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Oranlar ve sayılar (ADR-0083): kapasitesiz bölüm ve boş dönem 0, olmayan durum 0. */
class OccupancyTest {

    private static final Instant FROM = Instant.parse("2026-12-24T00:00:00Z");

    @Test
    void aSectionIsSoldOverCapacity() {
        assertThat(new EventOccupancy.Section("FLOOR", false, 500, 120).ratio()).isCloseTo(0.24, within(1e-9));
        assertThat(new EventOccupancy.Section("A", true, 0, 0).ratio()).isZero();
    }

    @Test
    void aResourceIsBookedOverThePeriod() {
        ReportPeriod period = new ReportPeriod(FROM, FROM.plusSeconds(86_400));

        assertThat(new ResourceOccupancy(UUID.randomUUID(), period, 180, 1440, null).ratio())
                .isCloseTo(0.125, within(1e-9));
        assertThat(new ResourceOccupancy(UUID.randomUUID(), period, 0, 0, null).ratio())
                .isZero();
    }

    @Test
    void aStatusNobodyReachedCountsZero() {
        Funnel funnel = new Funnel(Map.of(BookingStatus.CONFIRMED, 3L), null);

        assertThat(funnel.count(BookingStatus.CONFIRMED)).isEqualTo(3);
        assertThat(funnel.count(BookingStatus.EXPIRED)).isZero();
    }
}
