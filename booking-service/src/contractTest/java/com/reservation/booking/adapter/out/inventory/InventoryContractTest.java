package com.reservation.booking.adapter.out.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.contract.ServiceClientContractTest;
import com.reservation.platform.error.BusinessException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;

/**
 * booking'in inventory istemcisi ({@link HttpInventoryHolds}), inventory'nin booking için yazdığı sözleşmeye karşı
 * (ADR-0048; {@code inventory-service/src/contractTest/resources/contracts/booking}). Stub o sözleşmeden üretilir:
 * inventory bir alanı değiştirir de sözleşmeyi de değiştirirse bu test düşer; sözleşmeyi değiştirmezse inventory'nin
 * kendi testi düşer.
 *
 * <p>Yanıtın okunması ve hata kodlarının booking'in kararına çevrilmesi gerçek kodla; kimlikler sözleşmedeki
 * ({@code BookingBase}).
 */
@ServiceClientContractTest
@Import(HttpInventoryHolds.class)
@AutoConfigureStubRunner(ids = "com.reservation:inventory-service", generateStubs = true)
@TestPropertySource(
        properties = "spring.http.serviceclient.inventory.base-url="
                + "http://localhost:${stubborn.contract.stubrunner.runningstubs.inventory-service.port}")
class InventoryContractTest {

    static final UUID HOLDER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID PROVIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final Instant EXPIRES = Instant.parse("2026-12-14T10:10:00Z");
    static final UUID EVENT = id("10");
    static final UUID CANCELLED_EVENT = id("18");
    static final UUID MISSING_EVENT = id("19");
    static final UUID RESOURCE = id("30");
    static final UUID MISSING_RESOURCE = id("39");

    @Autowired
    HttpInventoryHolds inventory;

    @Test
    void theQuoteOfEachKindIsRead() {
        assertQuote(new HoldRef.Slot(EVENT, id("20")), "250.00");
        assertQuote(new HoldRef.Quantity(EVENT, "A", id("40")), "900.00");
        assertQuote(new HoldRef.Range(RESOURCE, id("50")), "1200.00");
    }

    @Test
    void aMissingHoldEventOrResourceIsAMissingHold() {
        assertBookingCode(() -> inventory.quote(new HoldRef.Slot(EVENT, id("29")), HOLDER), "BKG-BUS-0001");
        assertBookingCode(
                () -> inventory.quote(new HoldRef.Quantity(MISSING_EVENT, "A", id("49")), HOLDER), "BKG-BUS-0001");
        assertBookingCode(() -> inventory.quote(new HoldRef.Range(MISSING_RESOURCE, id("59")), HOLDER), "BKG-BUS-0001");
    }

    @Test
    void aHoldOfACancelledEventCannotBeBooked() {
        assertBookingCode(() -> inventory.quote(new HoldRef.Slot(CANCELLED_EVENT, id("28")), HOLDER), "BKG-BUS-0002");
    }

    @Test
    void eachKindIsSold() {
        assertThatCode(() -> inventory.confirm(new HoldRef.Slot(EVENT, id("20")), HOLDER))
                .doesNotThrowAnyException();
        assertThatCode(() -> inventory.confirm(new HoldRef.Quantity(EVENT, "A", id("40")), HOLDER))
                .doesNotThrowAnyException();
        assertThatCode(() -> inventory.confirm(new HoldRef.Range(RESOURCE, id("50")), HOLDER))
                .doesNotThrowAnyException();
    }

    @Test
    void aSaleThatLostItsPlacesIsSoldOut() {
        assertBookingCode(() -> inventory.confirm(new HoldRef.Slot(EVENT, id("21")), HOLDER), "BKG-BUS-0006");
        assertBookingCode(() -> inventory.confirm(new HoldRef.Quantity(EVENT, "A", id("41")), HOLDER), "BKG-BUS-0006");
    }

    // Eski rezervasyonun sağlayıcısı (ADR-0057): etkinlikten ya da kaynağın sahibinden; yeri yoksa boş.
    @Test
    void theProviderOfAPlaceIsRead() {
        assertThat(inventory.providerOf(new HoldRef.Slot(EVENT, id("20")))).contains(PROVIDER);
        assertThat(inventory.providerOf(new HoldRef.Quantity(EVENT, "A", id("40"))))
                .contains(PROVIDER);
        assertThat(inventory.providerOf(new HoldRef.Range(RESOURCE, id("50")))).contains(PROVIDER);
        assertThat(inventory.providerOf(new HoldRef.Slot(MISSING_EVENT, id("29"))))
                .isEmpty();
        assertThat(inventory.providerOf(new HoldRef.Range(MISSING_RESOURCE, id("59"))))
                .isEmpty();
    }

    private void assertQuote(HoldRef hold, String amount) {
        assertThat(inventory.quote(hold, HOLDER))
                .usingRecursiveComparison()
                // Stub tutarı sayı olarak yazar (250.0); ölçek değil değer karşılaştırılır.
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(new HoldQuote(
                        hold.holdId(), HOLDER, PROVIDER, Money.of(new BigDecimal(amount), "TRY"), EXPIRES));
    }

    private static void assertBookingCode(ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failed -> assertThat(failed.code()).isEqualTo(code));
    }

    private static UUID id(String suffix) {
        return UUID.fromString("019b1c3e-0000-7000-8000-0000000000" + suffix);
    }
}
