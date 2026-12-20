package com.reservation.inventory.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import com.reservation.inventory.application.port.in.EventCommands;
import com.reservation.inventory.application.port.in.EventQueries;
import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.ResourceCommands;
import com.reservation.inventory.application.port.in.ResourceQueries;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.contract.AbstractProducerContractBase;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * booking-service'in sözleşmeleri ({@code contracts/booking}) için inventory'nin tarafı (ADR-0048): teklif (ADR-0046) ve
 * satış (ADR-0042) uç noktaları, üç ayırma türünde; tek etkinlik ve tek kaynak (ADR-0057: eski rezervasyonların
 * sağlayıcısı). Use case'ler sözleşmedeki kimliklere göre yanıt verir; denetleyici,
 * JSON biçimi, güvenlik ({@code SERVICE}) ve hata yanıtı gerçek olandır.
 *
 * <p>Kimlikler sözleşmelerde yazılı; booking'in testi aynı kimliklerle stub'a gider. Son haneleri ayırır: {@code 2x} slot,
 * {@code 4x} adet, {@code 5x} aralık tutması; {@code x9} bulunmayan.
 */
@WebMvcTest({
    SlotHoldController.class,
    QuantityHoldController.class,
    RangeHoldController.class,
    EventController.class,
    ResourceController.class
})
abstract class BookingBase extends AbstractProducerContractBase {

    static final UUID HOLDER = UUID.fromString("44444444-4444-4444-8444-444444444444");

    // Satan sağlayıcı (ADR-0057): etkinliğin sağlayıcısı ve kaynağın sahibi.
    static final ProviderId PROVIDER = new ProviderId(UUID.fromString("11111111-1111-4111-8111-111111111111"));

    static final Instant EXPIRES = Instant.parse("2026-12-14T10:10:00Z");
    static final Instant SOLD = Instant.parse("2026-12-14T10:05:00Z");

    static final EventId EVENT = new EventId(id("10"));
    static final EventId CANCELLED_EVENT = new EventId(id("18"));
    static final EventId MISSING_EVENT = new EventId(id("19"));
    static final SectionCode SECTION = new SectionCode("A");
    static final ResourceId RESOURCE = new ResourceId(id("30"));
    static final ResourceId MISSING_RESOURCE = new ResourceId(id("39"));

    static final HoldId SLOT_HOLD = new HoldId(id("20"));
    static final HoldId SOLD_OUT_SLOT_HOLD = new HoldId(id("21"));
    static final HoldId CANCELLED_EVENT_SLOT_HOLD = new HoldId(id("28"));
    static final HoldId MISSING_SLOT_HOLD = new HoldId(id("29"));
    static final HoldId QUANTITY_HOLD = new HoldId(id("40"));
    static final HoldId SOLD_OUT_QUANTITY_HOLD = new HoldId(id("41"));
    static final HoldId MISSING_EVENT_QUANTITY_HOLD = new HoldId(id("49"));
    static final HoldId RANGE_HOLD = new HoldId(id("50"));
    static final HoldId MISSING_RESOURCE_RANGE_HOLD = new HoldId(id("59"));

    static final Money SLOT_PRICE = Money.of(new BigDecimal("250.00"), "TRY");
    static final Money QUANTITY_PRICE = Money.of(new BigDecimal("900.00"), "TRY");
    static final Money RANGE_PRICE = Money.of(new BigDecimal("1200.00"), "TRY");

    @MockitoBean
    SlotHoldCommands slots;

    @MockitoBean
    QuantityHoldCommands quantities;

    @MockitoBean
    RangeHoldCommands ranges;

    @MockitoBean
    EventCommands eventCommands;

    @MockitoBean
    EventQueries events;

    @MockitoBean
    ResourceCommands resourceCommands;

    @MockitoBean
    ResourceQueries resources;

    @Override
    protected String consumer() {
        return "booking-service";
    }

    // JUnit aynı sınıftaki birden çok @BeforeEach'in sırasını garanti etmez: hazırlık tek metotta, sırayla.
    @BeforeEach
    void stubs() {
        quotes();
        sales();
        providers();
    }

    private void quotes() {
        given(slots.quote(EVENT, SLOT_HOLD, HOLDER))
                .willReturn(new HoldQuote(SLOT_HOLD, HOLDER, PROVIDER, SLOT_PRICE, EXPIRES));
        given(slots.quote(EVENT, MISSING_SLOT_HOLD, HOLDER))
                .willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", MISSING_SLOT_HOLD.value()));
        given(slots.quote(CANCELLED_EVENT, CANCELLED_EVENT_SLOT_HOLD, HOLDER))
                .willThrow(new BusinessException(Reason.CONFLICT, "INV-BUS-0019", "CANCELLED"));

        given(quantities.quote(EVENT, SECTION, QUANTITY_HOLD, HOLDER))
                .willReturn(new HoldQuote(QUANTITY_HOLD, HOLDER, PROVIDER, QUANTITY_PRICE, EXPIRES));
        given(quantities.quote(MISSING_EVENT, SECTION, MISSING_EVENT_QUANTITY_HOLD, HOLDER))
                .willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", MISSING_EVENT.value()));

        given(ranges.quote(RESOURCE, RANGE_HOLD, HOLDER))
                .willReturn(new HoldQuote(RANGE_HOLD, HOLDER, PROVIDER, RANGE_PRICE, EXPIRES));
        given(ranges.quote(MISSING_RESOURCE, MISSING_RESOURCE_RANGE_HOLD, HOLDER))
                .willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0006", MISSING_RESOURCE.value()));
    }

    private void sales() {
        given(slots.confirm(EVENT, SLOT_HOLD, HOLDER, consumer()))
                .willReturn(new SlotSale(
                        SLOT_HOLD, EVENT, HOLDER, List.of(new SlotId(id("71"))), SLOT_PRICE, consumer(), SOLD));
        given(slots.confirm(EVENT, SOLD_OUT_SLOT_HOLD, HOLDER, consumer()))
                .willThrow(new BusinessException(Reason.CONFLICT, "INV-BUS-0011", List.of(id("72"))));

        given(quantities.confirm(EVENT, SECTION, QUANTITY_HOLD, HOLDER, consumer()))
                .willReturn(
                        new QuantitySale(QUANTITY_HOLD, EVENT, SECTION, HOLDER, 3, QUANTITY_PRICE, consumer(), SOLD));
        given(quantities.confirm(EVENT, SECTION, SOLD_OUT_QUANTITY_HOLD, HOLDER, consumer()))
                .willThrow(new BusinessException(Reason.CONFLICT, "INV-BUS-0020", 3, SECTION));

        given(ranges.confirm(RESOURCE, RANGE_HOLD, HOLDER, consumer()))
                .willReturn(new RangeSale(
                        RANGE_HOLD,
                        RESOURCE,
                        HOLDER,
                        new TimeRange(Instant.parse("2026-12-20T09:00:00Z"), Instant.parse("2026-12-20T10:00:00Z")),
                        RANGE_PRICE,
                        consumer(),
                        SOLD));
    }

    /** Eski rezervasyonun sağlayıcısı (ADR-0057): etkinlikten ya da kaynaktan; yoksa 404. */
    private void providers() {
        given(events.get(eq(EVENT), any(Requester.class)))
                .willReturn(new Event(
                        EVENT,
                        PROVIDER,
                        "Konser",
                        RESOURCE,
                        Instant.parse("2026-12-20T19:00:00Z"),
                        Instant.parse("2026-12-20T21:00:00Z"),
                        Map.of(SECTION, SLOT_PRICE),
                        EventStatus.PUBLISHED,
                        1));
        given(events.get(eq(MISSING_EVENT), any(Requester.class)))
                .willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", MISSING_EVENT.value()));

        given(resources.get(RESOURCE))
                .willReturn(new Resource(
                        RESOURCE,
                        PROVIDER,
                        "Salon",
                        List.of(new Section(SECTION, List.of(new SlotRow("1", 10)))),
                        Duration.ZERO,
                        null));
        given(resources.get(MISSING_RESOURCE))
                .willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0006", MISSING_RESOURCE.value()));
    }

    private static UUID id(String suffix) {
        return UUID.fromString("019b1c3e-0000-7000-8000-0000000000" + suffix);
    }
}
