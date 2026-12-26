package com.reservation.inventory.adapter.out.messaging;

import com.reservation.inventory.application.port.out.CatalogEvents.EventChange;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * Katalog olaylarının sözleşmelerinin tabanı (ADR-0083, {@code contracts/reporting/catalog}; ADR-0094,
 * {@code contracts/booking/catalog}). Tetik yayıncıyı
 * ({@link OutboxCatalogEvents}) gerçek eşlemesiyle çağırır; Kafka yerine platformun outbox'ı yakalar (ADR-0075).
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class CatalogEventsBase {

    static final ProviderId PROVIDER = new ProviderId(uuid("a1"));
    static final ResourceId ARENA = new ResourceId(uuid("f6"));

    @Autowired
    SentMessages sent;

    private OutboxCatalogEvents events;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        events = new OutboxCatalogEvents(sent.outbox());
    }

    /** Numaralı (3 slot) ve ayakta (500) iki bölümlü, kiralanamayan kaynak. */
    public void resourceDefined() {
        events.resourceDefined(
                new Resource(
                        ARENA,
                        PROVIDER,
                        "Ankara Arena",
                        List.of(
                                new Section(new SectionCode("A"), List.of(new SlotRow("1", 3))),
                                Section.standing(new SectionCode("FLOOR"), 500)),
                        Duration.ofMinutes(30),
                        null,
                        null),
                Instant.parse("2026-12-20T09:00:00Z"));
    }

    /** Taslak yayınlandı: sürüm 1. */
    public void eventPublished() {
        events.eventChanged(
                new Event(
                        new EventId(uuid("c6")),
                        PROVIDER,
                        "Konser",
                        ARENA,
                        Instant.parse("2026-12-24T19:00:00Z"),
                        Instant.parse("2026-12-24T22:00:00Z"),
                        Map.of(new SectionCode("A"), Money.of(new BigDecimal("250.00"), "TRY")),
                        EventStatus.PUBLISHED,
                        1),
                EventChange.PUBLISHED,
                Instant.parse("2026-12-20T09:05:00Z"));
    }

    /** Sağlayıcı etkinliği iptal etti (ADR-0094): sürüm 2; booking onaylı rezervasyonlarını iptale sokar. */
    public void eventCancelled() {
        events.eventChanged(
                new Event(
                        new EventId(uuid("c6")),
                        PROVIDER,
                        "Konser",
                        ARENA,
                        Instant.parse("2026-12-24T19:00:00Z"),
                        Instant.parse("2026-12-24T22:00:00Z"),
                        Map.of(new SectionCode("A"), Money.of(new BigDecimal("250.00"), "TRY")),
                        EventStatus.CANCELLED,
                        2),
                EventChange.CANCELLED,
                Instant.parse("2026-12-20T09:10:00Z"));
    }

    /** Sağlayıcı kaynağı kapattı (ADR-0094): olay yalnızca kaynağı taşır. */
    public void resourceClosed() {
        Instant at = Instant.parse("2026-12-20T09:20:00Z");
        events.resourceClosed(
                new Resource(
                        ARENA,
                        PROVIDER,
                        "Ankara Arena",
                        List.of(Section.standing(new SectionCode("FLOOR"), 500)),
                        Duration.ofMinutes(30),
                        null,
                        at),
                at);
    }

    private static UUID uuid(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }
}
