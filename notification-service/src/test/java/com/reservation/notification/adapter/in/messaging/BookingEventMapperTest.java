package com.reservation.notification.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.CancellationReason;
import com.reservation.notification.domain.NoticeType;
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Olaydan bildirime: ayırma türü, dil, tanınmayan tür (ADR-0072). */
class BookingEventMapperTest {

    private static final String EVENT = "0193f0a0-0000-7000-8000-000000000001";
    private static final String RESOURCE = "0193f0a0-0000-7000-8000-000000000002";

    @Test
    void eachAllocationKindBecomesItsDomainRecord() {
        assertThat(notice(new SlotAllocation(EVENT, UUID.randomUUID().toString()), BookingEventType.CREATED)
                        .allocation())
                .isEqualTo(new Allocation.Slot(UUID.fromString(EVENT)));
        assertThat(notice(
                                new QuantityAllocation(
                                        EVENT, "SAHA", UUID.randomUUID().toString()),
                                BookingEventType.CREATED)
                        .allocation())
                .isEqualTo(new Allocation.Quantity(UUID.fromString(EVENT), "SAHA"));
        assertThat(notice(new RangeAllocation(RESOURCE, UUID.randomUUID().toString()), BookingEventType.CREATED)
                        .allocation())
                .isEqualTo(new Allocation.Range(UUID.fromString(RESOURCE)));
    }

    @Test
    void theNoticeCarriesTypeAmountAndLanguage() {
        BookingNotice notice =
                notice(new SlotAllocation(EVENT, UUID.randomUUID().toString()), BookingEventType.CONFIRMED);

        assertThat(notice.type()).isEqualTo(NoticeType.CONFIRMED);
        assertThat(notice.amount()).isEqualByComparingTo("250.00");
        assertThat(notice.currency().getCurrencyCode()).isEqualTo("TRY");
        assertThat(notice.locale()).isEqualTo(Locale.ENGLISH);
        assertThat(notice.email()).isEqualTo("john@reservation.test");
    }

    /** Yeni bir olay türünü (booking'in sonraki sürümü) bu sürüm UNKNOWN okur ve atlar: hata değil. */
    @Test
    void anUnknownTypeIsSkipped() {
        assertThat(BookingEventMapper.toNotice(
                        event(new SlotAllocation(EVENT, UUID.randomUUID().toString()), BookingEventType.UNKNOWN)))
                .isEmpty();
    }

    /** Ödeme isteği (ADR-0074) müşteriye bildirilmez: sonucu (CONFIRMED ya da FAILED) bildirilir. */
    @Test
    void aPaymentRequestHasNoNotice() {
        assertThat(BookingEventMapper.toNotice(event(
                        new SlotAllocation(EVENT, UUID.randomUUID().toString()), BookingEventType.PAYMENT_REQUESTED)))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "CREATED,CREATED",
        "CONFIRMED,CONFIRMED",
        "FAILED,FAILED",
        "EXPIRED,EXPIRED",
        "CANCELLED,CANCELLED",
        "CANCEL_REJECTED,CANCEL_REJECTED"
    })
    void eachKnownTypeHasItsNotice(BookingEventType type, NoticeType expected) {
        assertThat(notice(new SlotAllocation(EVENT, UUID.randomUUID().toString()), type)
                        .type())
                .isEqualTo(expected);
    }

    /** İptal isteği (ADR-0094) saga'nın işi; sonucu (CANCELLED, CANCEL_REJECTED) nedeniyle bildirilir. */
    @Test
    void aCancellationRequestHasNoNoticeAndTheOutcomeCarriesTheReason() {
        assertThat(BookingEventMapper.toNotice(event(
                        new SlotAllocation(EVENT, UUID.randomUUID().toString()), BookingEventType.CANCEL_REQUESTED)))
                .isEmpty();

        BookingEvent cancelled = BookingEvent.newBuilder(
                        event(new SlotAllocation(EVENT, UUID.randomUUID().toString()), BookingEventType.CANCELLED))
                .setCancellation(com.reservation.events.booking.CancellationReason.EVENT_CANCELLED)
                .build();
        BookingEvent unknownReason = BookingEvent.newBuilder(cancelled)
                .setCancellation(com.reservation.events.booking.CancellationReason.UNKNOWN)
                .build();

        assertThat(BookingEventMapper.toNotice(cancelled).orElseThrow().cancellation())
                .isEqualTo(CancellationReason.EVENT_CANCELLED);
        assertThat(BookingEventMapper.toNotice(unknownReason).orElseThrow().cancellation())
                .isNull();
        assertThat(notice(new SlotAllocation(EVENT, UUID.randomUUID().toString()), BookingEventType.CONFIRMED)
                        .cancellation())
                .isNull();
    }

    /** Birleşimin dışında bir nesne yalnızca kod hatasıyla gelir (deserializer şemayı okur): 500'ün sınıfı. */
    @Test
    void anAllocationOutsideTheSchemaIsASystemError() {
        assertThatThrownBy(() -> BookingEventMapper.toNotice(event("slot", BookingEventType.CREATED)))
                .isInstanceOf(SystemException.class);
    }

    private static BookingNotice notice(Object allocation, BookingEventType type) {
        return BookingEventMapper.toNotice(event(allocation, type)).orElseThrow();
    }

    private static BookingEvent event(Object allocation, BookingEventType type) {
        return BookingEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(Instant.parse("2026-12-21T10:00:00Z"))
                .setBookingId(UUID.randomUUID().toString())
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(UUID.randomUUID().toString())
                .setAllocation(allocation)
                .setPrice(new Money(new BigDecimal("250.00"), "TRY"))
                .setExpiresAt(Instant.parse("2026-12-21T10:10:00Z"))
                .setRecipient(new Recipient("john@reservation.test", "en"))
                .build();
    }
}
