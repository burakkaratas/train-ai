package com.reservation.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Domain testi: düz Java, Spring yok, milisaniyeler içinde çalışır (ADR-0006, ADR-0010). */
class EventTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final Instant NEXT_MONTH = NOW.plus(Duration.ofDays(30));
    static final Instant NEXT_MONTH_END = NEXT_MONTH.plus(Duration.ofHours(2));

    static final Requester ORHAN = Requester.user(UUID.fromString("11111111-1111-4111-8111-111111111111"));
    static final Requester ZEYNEP = Requester.user(UUID.fromString("22222222-2222-4222-8222-222222222222"));
    static final Requester ADA = Requester.administrator(UUID.fromString("33333333-3333-4333-8333-333333333333"));

    /** Kural ihlali: tip, sebep ve kod (ADR-0016). Mesaj değil kod karşılaştırılır; mesaj katalogda değişebilir. */
    static void assertRejected(ThrowingCallable call, Reason reason, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, rejected -> {
            assertThat(rejected.reason()).isEqualTo(reason);
            assertThat(rejected.code()).isEqualTo(code);
        });
    }

    static void assertInvalid(ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        invalid -> assertThat(invalid.code()).isEqualTo(code));
    }

    /** orhan'ın kaynağı: A bölümü 2 sıra (10 + 10), B bölümü 1 sıra (5); 25 koltuk. */
    static final Resource ARENA = Resource.define(
            ResourceId.newId(NOW.toEpochMilli()),
            ORHAN,
            "Ankara Arena",
            List.of(
                    new Section(new SectionCode("A"), List.of(new SeatRow("1", 10), new SeatRow("2", 10))),
                    new Section(new SectionCode("B"), List.of(new SeatRow("1", 5)))),
            Duration.ofMinutes(30),
            null);

    static final List<SectionPrice> PRICES = List.of(price("A", "750"), price("B", "300"));

    static SectionPrice price(String section, String amount) {
        return new SectionPrice(new SectionCode(section), Money.of(new BigDecimal(amount), "TRY"));
    }

    /** orhan'ın taslağı. */
    static Event draft() {
        return draft(PRICES);
    }

    static Event draft(List<SectionPrice> prices) {
        return Event.draft(
                EventId.newId(NOW.toEpochMilli()), ORHAN, "Konser", ARENA, NEXT_MONTH, NEXT_MONTH_END, prices, NOW);
    }

    @Test
    void newEventIsDraftOwnedByItsCreator() {
        assertThat(draft())
                .extracting(Event::status, Event::providerId)
                .containsExactly(EventStatus.DRAFT, ORHAN.asProvider());
    }

    /**
     * Yeni etkinlik sürüm 0'dır; komutlar okudukları sürümü taşır, artırmaz. Yeni sürümü depo yazar (ADR-0028): domain
     * sürümü artırsaydı, hiçbir alanı değiştirmeyen bir komut da yeni sürüm üretirdi.
     */
    @Test
    void commandsCarryTheVersionTheyRead() {
        Event draft = draft();

        assertThat(draft.version()).isZero();
        assertThat(draft.publish(ORHAN).version()).isZero();
        assertThat(draft.publish(ORHAN).cancel(ORHAN).version()).isZero();
    }

    /** ADR-0037: koltuksuz kaynakta (toplantı odası) koltuklu etkinlik açılmaz; sahiplik önce denetlenir. */
    @Test
    void aSeatedEventNeedsASeatedResource() {
        Resource room = RangeHoldTest.ROOM;

        assertRejected(
                () -> Event.draft(
                        EventId.newId(0), ORHAN, "Toplantı", room, NEXT_MONTH, NEXT_MONTH_END, List.of(), NOW),
                Reason.CONFLICT,
                "INV-BUS-0015");
        assertRejected(
                () -> Event.draft(
                        EventId.newId(0), ZEYNEP, "Toplantı", room, NEXT_MONTH, NEXT_MONTH_END, List.of(), NOW),
                Reason.ACCESS_DENIED,
                "INV-BUS-0007");
    }

    @Test
    void eventMustStartInTheFuture() {

        assertInvalid(
                () -> Event.draft(
                        EventId.newId(0), ORHAN, "Konser", ARENA, NOW, NOW.plus(Duration.ofHours(2)), PRICES, NOW),
                "INV-VAL-0004");
    }

    /**
     * Web katmanındaki {@code @NotBlank} bu isteği önce durdurur, bu yüzden IT'ler bu satırlara hiç ulaşmaz. Domain
     * kuralı kendi başına da geçerli olmalı: başka bir giriş noktası (Kafka, toplu yükleme) web doğrulamasından
     * geçmez. Kapsam raporu bu iki dalı kırmızı gösterdi (step-01.20).
     */
    @Test
    void nameMustNotBeBlank() {
        assertInvalid(
                () -> Event.draft(EventId.newId(0), ORHAN, " ", ARENA, NEXT_MONTH, NEXT_MONTH_END, PRICES, NOW),
                "INV-VAL-0001");
    }

    /** ADR-0031: etkinlik kaynağındadır; kaynağın her bölümünün fiyatı var. */
    @Nested
    class Pricing {

        @Test
        void theEventKeepsItsResourceAndOnePricePerSection() {
            Event draft = draft();

            assertThat(draft.resourceId()).isEqualTo(ARENA.id());
            assertThat(draft.prices())
                    .containsOnlyKeys(new SectionCode("A"), new SectionCode("B"))
                    .containsEntry(new SectionCode("A"), Money.of(new BigDecimal("750.00"), "TRY"));
        }

        @Test
        void everySectionNeedsAPrice() {
            assertInvalid(() -> draft(List.of(price("A", "750"))), "INV-VAL-0012");
        }

        @Test
        void aPriceForASectionTheResourceDoesNotHaveIsRejected() {
            assertInvalid(() -> draft(List.of(price("A", "750"), price("B", "300"), price("C", "1"))), "INV-VAL-0013");
        }

        @Test
        void aSectionIsPricedOnce() {
            assertInvalid(
                    () -> draft(List.of(price("A", "750"), price("A", "700"), price("B", "300"))), "INV-VAL-0018");
        }

        @Test
        void allPricesShareOneCurrency() {
            SectionPrice euro = new SectionPrice(new SectionCode("B"), Money.of(BigDecimal.TEN, "EUR"));

            assertInvalid(() -> draft(List.of(price("A", "750"), euro)), "INV-VAL-0015");
        }

        /** Sahiplik önce: başkasının kaynağını deneyen, fiyat hatasından kaynağın bölümlerini öğrenmez. */
        @Test
        void onlyTheOwnerOfTheResourceOpensEventsInIt() {
            assertRejected(
                    () -> Event.draft(
                            EventId.newId(0), ZEYNEP, "Konser", ARENA, NEXT_MONTH, NEXT_MONTH_END, List.of(), NOW),
                    Reason.ACCESS_DENIED,
                    "INV-BUS-0007");
            assertThat(Event.draft(EventId.newId(0), ADA, "Konser", ARENA, NEXT_MONTH, NEXT_MONTH_END, PRICES, NOW)
                            .providerId())
                    .isEqualTo(ADA.asProvider());
        }
    }

    @Test
    void draftCanBePublishedOnce() {
        Event published = draft().publish(ORHAN);

        assertThat(published.status()).isEqualTo(EventStatus.PUBLISHED);
        assertRejected(() -> published.publish(ORHAN), Reason.CONFLICT, "INV-BUS-0002");
    }

    @Test
    void commandsReturnNewInstanceAndLeaveOriginalUnchanged() {
        Event original = draft();

        Event published = original.publish(ORHAN);

        assertThat(original.status()).isEqualTo(EventStatus.DRAFT);
        assertThat(published).isNotSameAs(original);
    }

    @Test
    void cancelledEventCannotBeChanged() {
        Event cancelled = draft().publish(ORHAN).cancel(ORHAN);

        assertThat(cancelled.status()).isEqualTo(EventStatus.CANCELLED);
        assertRejected(() -> cancelled.cancel(ORHAN), Reason.CONFLICT, "INV-BUS-0003");
        assertRejected(
                () -> cancelled.reschedule(NEXT_MONTH.plusSeconds(60), NOW, ORHAN), Reason.CONFLICT, "INV-BUS-0003");
    }

    /** ADR-0036: etkinliğin bir sonu var; sıfır ya da eksi süre olmaz. */
    @Test
    void theEndMustBeAfterTheStart() {
        assertInvalid(
                () -> Event.draft(EventId.newId(0), ORHAN, "Konser", ARENA, NEXT_MONTH, NEXT_MONTH, PRICES, NOW),
                "INV-VAL-0024");
        assertThat(draft().schedule().duration()).isEqualTo(Duration.ofHours(2));
    }

    /** Ertelenen etkinliğin süresi korunur; kapladığı aralık bitiş ve kaynağın hazırlık süresi (30 dakika). */
    @Test
    void rescheduleKeepsTheDurationAndTheOccupancyAddsTheTurnover() {
        Instant later = NEXT_MONTH.plus(Duration.ofDays(7));
        Event moved = draft().reschedule(later, NOW, ORHAN);

        assertThat(moved.endsAt()).isEqualTo(later.plus(Duration.ofHours(2)));
        assertThat(moved.occupancyOn(ARENA)).isEqualTo(new TimeRange(later, later.plus(Duration.ofMinutes(150))));
    }

    @Test
    void rescheduleKeepsStatusAndRequiresFuture() {
        Event published = draft().publish(ORHAN);
        Instant later = NEXT_MONTH.plus(Duration.ofDays(7));

        assertThat(published.reschedule(later, NOW, ORHAN))
                .extracting(Event::startsAt, Event::status)
                .containsExactly(later, EventStatus.PUBLISHED);
        assertInvalid(() -> published.reschedule(NOW.minusSeconds(1), NOW, ORHAN), "INV-VAL-0004");
    }

    /** Hata mesajı ve log kimliği {0} olarak yazar: kayıt (record) biçimi "EventId[value=...]" değil, çıplak UUID. */
    @Test
    void idsAreWrittenAsTheBareUuid() {
        UUID value = UUID.fromString("0193f000-0000-7000-8000-000000000001");

        assertThat(new EventId(value)).hasToString(value.toString());
        assertThat(new ProviderId(value)).hasToString(value.toString());
    }

    /** ADR-0014: etkinliği sahibi ve yönetici yönetir; taslağı sadece onlar görür. */
    @Nested
    class Ownership {

        @Test
        void anotherProviderCannotManageTheEvent() {
            Event published = draft().publish(ORHAN);

            assertRejected(() -> published.cancel(ZEYNEP), Reason.ACCESS_DENIED, "INV-BUS-0004");
            assertRejected(
                    () -> published.reschedule(NEXT_MONTH.plusSeconds(60), NOW, ZEYNEP),
                    Reason.ACCESS_DENIED,
                    "INV-BUS-0004");
            assertRejected(() -> draft().publish(ZEYNEP), Reason.ACCESS_DENIED, "INV-BUS-0004");
        }

        @Test
        void adminManagesEveryEvent() {
            assertThat(draft().publish(ADA).cancel(ADA).status()).isEqualTo(EventStatus.CANCELLED);
        }

        /** Sahibi olmayan biri hata mesajından etkinliğin durumunu öğrenemez: önce sahiplik denetlenir. */
        @Test
        void ownershipIsCheckedBeforeState() {
            Event cancelled = draft().cancel(ORHAN);

            assertRejected(() -> cancelled.cancel(ZEYNEP), Reason.ACCESS_DENIED, "INV-BUS-0004");
        }

        @Test
        void draftIsVisibleOnlyToOwnerAndAdmin() {
            Event draft = draft();

            assertThat(draft.isVisibleTo(ORHAN)).isTrue();
            assertThat(draft.isVisibleTo(ADA)).isTrue();
            assertThat(draft.isVisibleTo(ZEYNEP)).isFalse();
            assertThat(draft.publish(ORHAN).isVisibleTo(ZEYNEP)).isTrue();
        }
    }

    /** Koltuk tutma yalnızca yayınlanmış ve başlamamış etkinlikte (ADR-0032). */
    @Nested
    class Holding {

        @Test
        void aPublishedEventThatHasNotStartedIsHoldable() {
            draft().publish(ORHAN).requireHoldable(NEXT_MONTH.minusMillis(1));
        }

        @Test
        void aDraftOrCancelledEventIsNotHoldable() {
            assertRejected(() -> draft().requireHoldable(NOW), Reason.CONFLICT, "INV-BUS-0009");
            assertRejected(
                    () -> draft().publish(ORHAN).cancel(ORHAN).requireHoldable(NOW), Reason.CONFLICT, "INV-BUS-0009");
        }

        @Test
        void anEventThatHasStartedIsNotHoldable() {
            assertRejected(() -> draft().publish(ORHAN).requireHoldable(NEXT_MONTH), Reason.CONFLICT, "INV-BUS-0010");
        }
    }
}
