package com.reservation.inventory.adapter.out.messaging;

import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SoldUnits;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * inventory'nin satış olaylarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0076, ADR-0094): saga ve reporting için
 * ({@code contracts/saga/events}, {@code contracts/reporting/events}). Tetik yayıncıyı ({@link OutboxSaleEvents}) gerçek eşlemesiyle çağırır, broker
 * yerine platformun outbox'ı yakalar (ADR-0075). HTTP sözleşmelerinin tabanı ayrı ({@code adapter.in.web.BookingBase}).
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class SaleEventsBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final Instant AT = Instant.parse("2026-12-21T10:01:02Z");
    static final ProviderId PROVIDER = new ProviderId(UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1"));

    @Autowired
    SentMessages sent;

    private OutboxSaleEvents events;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        events = new OutboxSaleEvents(sent.outbox());
    }

    /** Parası alınan rezervasyonun tutması satıldı: saga rezervasyonu onaylatır. */
    public void holdSold() {
        events.sold(
                allocation("b3", "d3"),
                PROVIDER,
                new SoldUnits.Quantity(new EventId(uuid("c3")), new SectionCode("FLOOR"), 2),
                uuid("93"),
                AT);
    }

    /** Okuma modeli için (ADR-0083): iki bölüme yayılan slotlar, bölüm başına sayı. */
    public void slotsSoldInTwoSections() {
        events.sold(
                new BookingAllocation(
                        uuid("b6"), CUSTOMER, new HoldId(uuid("d6")), new Target.Slot(new EventId(uuid("c6")))),
                PROVIDER,
                SoldUnits.Slots.of(new EventId(uuid("c6")), Map.of(new SectionCode("A"), 2, new SectionCode("B"), 1)),
                uuid("96"),
                AT);
    }

    /** Okuma modeli için: kaynakta iki saatlik aralık. */
    public void rangeSold() {
        ResourceId court = new ResourceId(uuid("f7"));
        events.sold(
                new BookingAllocation(uuid("b7"), CUSTOMER, new HoldId(uuid("d7")), new Target.Range(court)),
                PROVIDER,
                new SoldUnits.Range(
                        court,
                        new TimeRange(Instant.parse("2026-12-24T18:00:00Z"), Instant.parse("2026-12-24T20:00:00Z"))),
                uuid("97"),
                AT);
    }

    /** Satılamadı (tutmanın süresi doldu): saga iadeyi komut eder. */
    public void saleRejected() {
        events.rejected(allocation("b5", "d5"), uuid("95"), "INV-BUS-0012", AT);
    }

    /** Geri alındı (ADR-0094): saga iadeyi komut eder; okuma modeli aralığı düşer. */
    public void saleReleased() {
        ResourceId court = new ResourceId(uuid("f1"));
        events.released(
                new BookingAllocation(uuid("b8"), CUSTOMER, new HoldId(uuid("d8")), new Target.Range(court)),
                PROVIDER,
                new SoldUnits.Range(
                        court,
                        new TimeRange(Instant.parse("2026-12-24T18:00:00Z"), Instant.parse("2026-12-24T20:00:00Z"))),
                uuid("98"),
                AT);
    }

    /** Geri alınamadı (etkinlik başlamış): saga rezervasyonu onaylı bırakır. */
    public void releaseRejected() {
        events.releaseRejected(allocation("b9", "d9"), uuid("99"), "INV-BUS-0021", AT);
    }

    private static BookingAllocation allocation(String booking, String hold) {
        return new BookingAllocation(
                uuid(booking),
                CUSTOMER,
                new HoldId(uuid(hold)),
                new Target.Quantity(new EventId(uuid("c3")), new SectionCode("FLOOR")));
    }

    private static UUID uuid(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }
}
