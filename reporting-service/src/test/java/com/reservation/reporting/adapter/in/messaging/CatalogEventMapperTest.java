package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.inventory.CatalogEntry;
import com.reservation.events.inventory.CatalogEntryStatus;
import com.reservation.events.inventory.CatalogEvent;
import com.reservation.events.inventory.CatalogEventType;
import com.reservation.events.inventory.ResourceDefinition;
import com.reservation.events.inventory.SectionCapacity;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.CatalogStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** inventory'nin katalog olayından değişikliğe (ADR-0083): durum kayıttan, tanınmayan durum DLT'ye. */
class CatalogEventMapperTest {

    static final Instant AT = Instant.parse("2026-12-20T09:05:00Z");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");
    static final UUID RESOURCE = UUID.fromString("0193f0a0-0000-7000-8000-0000000000f6");
    static final UUID EVENT = UUID.fromString("0193f0a0-0000-7000-8000-0000000000c6");
    static final UUID MESSAGE = UUID.fromString("0193f0a0-0000-7000-8000-0000000000e7");
    static final Instant STARTS = Instant.parse("2026-12-24T19:00:00Z");
    static final Instant ENDS = Instant.parse("2026-12-24T22:00:00Z");

    @Test
    void aResourceBringsItsSections() {
        CatalogChange change = CatalogEventMapper.change(event(CatalogEventType.RESOURCE_DEFINED)
                .setResource(new ResourceDefinition(
                        "Ankara Arena",
                        List.of(new SectionCapacity("A", 3, true), new SectionCapacity("FLOOR", 500, false)),
                        30))
                .build());

        assertThat(change)
                .isEqualTo(new CatalogChange.ResourceDefined(
                        PROVIDER,
                        RESOURCE,
                        List.of(
                                new CatalogChange.SectionCapacity("A", 3, true),
                                new CatalogChange.SectionCapacity("FLOOR", 500, false)),
                        AT,
                        MESSAGE));
    }

    @Test
    void anEventChangeCarriesTheEventAfterTheChange() {
        CatalogChange change =
                CatalogEventMapper.change(entry(CatalogEventType.EVENT_RESCHEDULED, CatalogEntryStatus.PUBLISHED, 3)
                        .build());

        assertThat(change)
                .isEqualTo(new CatalogChange.EventChanged(
                        PROVIDER, EVENT, RESOURCE, "Konser", STARTS, ENDS, CatalogStatus.PUBLISHED, 3, AT, MESSAGE));
    }

    /** Durum olayın türünden değil kayıttan: türü ne olursa olsun kayıttaki durum yazılır. */
    @Test
    void theStatusComesFromTheEntry() {
        assertThat(statusOf(CatalogEventType.EVENT_PUBLISHED, CatalogEntryStatus.PUBLISHED))
                .isEqualTo(CatalogStatus.PUBLISHED);
        assertThat(statusOf(CatalogEventType.EVENT_CANCELLED, CatalogEntryStatus.CANCELLED))
                .isEqualTo(CatalogStatus.CANCELLED);
        assertThat(statusOf(CatalogEventType.EVENT_RESCHEDULED, CatalogEntryStatus.DRAFT))
                .isEqualTo(CatalogStatus.DRAFT);
    }

    /** Tanınmayan tür ve kaynağın kapatılması (ADR-0094, booking'in işi) okuma modelini değiştirmez. */
    @Test
    void anUnknownTypeIsSkipped() {
        assertThat(CatalogEventMapper.change(event(CatalogEventType.UNKNOWN).build()))
                .isNull();
        assertThat(CatalogEventMapper.change(
                        event(CatalogEventType.RESOURCE_CLOSED).build()))
                .isNull();
    }

    /** Atlansa etkinliğin son sürümü kaybolurdu: DLT'ye gider, yükseltmeden sonra yeniden okunur. */
    @Test
    void anUnknownStatusCannotBeWritten() {
        assertThatThrownBy(() ->
                        CatalogEventMapper.change(entry(CatalogEventType.EVENT_PUBLISHED, CatalogEntryStatus.UNKNOWN, 2)
                                .build()))
                .isInstanceOfSatisfying(SystemException.class, e -> {
                    assertThat(e.code()).isEqualTo("RPT-SYS-0001");
                    assertThat(e.args()).containsExactly("event.status", CatalogEntryStatus.UNKNOWN);
                });
    }

    @Test
    void theTypeNeedsItsRecord() {
        assertMissing(event(CatalogEventType.RESOURCE_DEFINED).build(), "resource");
        assertMissing(event(CatalogEventType.EVENT_CANCELLED).build(), "event");
    }

    private static CatalogStatus statusOf(CatalogEventType type, CatalogEntryStatus status) {
        CatalogChange change = CatalogEventMapper.change(entry(type, status, 2).build());
        assertThat(change).isInstanceOf(CatalogChange.EventChanged.class);
        return ((CatalogChange.EventChanged) change).status();
    }

    private static void assertMissing(CatalogEvent event, String field) {
        assertThatThrownBy(() -> CatalogEventMapper.change(event)).isInstanceOfSatisfying(SystemException.class, e -> {
            assertThat(e.code()).isEqualTo("RPT-SYS-0001");
            assertThat(e.args()).first().isEqualTo(field);
        });
    }

    static CatalogEvent.Builder entry(CatalogEventType type, CatalogEntryStatus status, long version) {
        return event(type).setEvent(new CatalogEntry(EVENT.toString(), "Konser", STARTS, ENDS, status, version));
    }

    static CatalogEvent.Builder event(CatalogEventType type) {
        return CatalogEvent.newBuilder()
                .setEventId(MESSAGE.toString())
                .setType(type)
                .setOccurredAt(AT)
                .setProviderId(PROVIDER.toString())
                .setResourceId(RESOURCE.toString());
    }
}
