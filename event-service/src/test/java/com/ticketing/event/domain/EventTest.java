package com.ticketing.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.BusinessException.Reason;
import com.ticketing.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Domain testi: düz Java, Spring yok, milisaniyeler içinde çalışır (ADR-0006, ADR-0010). */
class EventTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final Instant NEXT_MONTH = NOW.plus(Duration.ofDays(30));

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

    /** orhan'ın taslağı. */
    static Event draft() {
        return Event.draft(
                EventId.newId(NOW.toEpochMilli()), ORHAN.asOrganizer(), "Konser", "Ankara Arena", NEXT_MONTH, 500, NOW);
    }

    @Test
    void newEventIsDraftOwnedByItsCreator() {
        assertThat(draft())
                .extracting(Event::status, Event::organizerId)
                .containsExactly(EventStatus.DRAFT, ORHAN.asOrganizer());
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

    @Test
    void eventMustStartInTheFuture() {
        assertInvalid(
                () -> Event.draft(EventId.newId(0), ORHAN.asOrganizer(), "Konser", "Ankara", NOW, 500, NOW),
                "EVT-VAL-0004");
    }

    /**
     * Web katmanındaki {@code @NotBlank} bu isteği önce durdurur, bu yüzden IT'ler bu satırlara hiç ulaşmaz. Domain
     * kuralı kendi başına da geçerli olmalı: başka bir giriş noktası (Kafka, toplu yükleme) web doğrulamasından
     * geçmez. Kapsam raporu bu iki dalı kırmızı gösterdi (step-01.20).
     */
    @Test
    void nameAndVenueMustNotBeBlank() {
        assertInvalid(
                () -> Event.draft(EventId.newId(0), ORHAN.asOrganizer(), " ", "Ankara", NEXT_MONTH, 500, NOW),
                "EVT-VAL-0001");
        assertInvalid(
                () -> Event.draft(EventId.newId(0), ORHAN.asOrganizer(), "Konser", "", NEXT_MONTH, 500, NOW),
                "EVT-VAL-0002");
    }

    @Test
    void capacityMustBePositive() {
        assertInvalid(
                () -> Event.draft(EventId.newId(0), ORHAN.asOrganizer(), "Konser", "Ankara", NEXT_MONTH, 0, NOW),
                "EVT-VAL-0003");
    }

    @Test
    void draftCanBePublishedOnce() {
        Event published = draft().publish(ORHAN);

        assertThat(published.status()).isEqualTo(EventStatus.PUBLISHED);
        assertRejected(() -> published.publish(ORHAN), Reason.CONFLICT, "EVT-BUS-0002");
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
        assertRejected(() -> cancelled.cancel(ORHAN), Reason.CONFLICT, "EVT-BUS-0003");
        assertRejected(
                () -> cancelled.reschedule(NEXT_MONTH.plusSeconds(60), NOW, ORHAN), Reason.CONFLICT, "EVT-BUS-0003");
    }

    @Test
    void rescheduleKeepsStatusAndRequiresFuture() {
        Event published = draft().publish(ORHAN);
        Instant later = NEXT_MONTH.plus(Duration.ofDays(7));

        assertThat(published.reschedule(later, NOW, ORHAN))
                .extracting(Event::startsAt, Event::status)
                .containsExactly(later, EventStatus.PUBLISHED);
        assertInvalid(() -> published.reschedule(NOW.minusSeconds(1), NOW, ORHAN), "EVT-VAL-0004");
    }

    /** Hata mesajı ve log kimliği {0} olarak yazar: kayıt (record) biçimi "EventId[value=...]" değil, çıplak UUID. */
    @Test
    void idsAreWrittenAsTheBareUuid() {
        UUID value = UUID.fromString("0193f000-0000-7000-8000-000000000001");

        assertThat(new EventId(value)).hasToString(value.toString());
        assertThat(new OrganizerId(value)).hasToString(value.toString());
    }

    /** ADR-0014: etkinliği sahibi ve yönetici yönetir; taslağı sadece onlar görür. */
    @Nested
    class Ownership {

        @Test
        void anotherOrganizerCannotManageTheEvent() {
            Event published = draft().publish(ORHAN);

            assertRejected(() -> published.cancel(ZEYNEP), Reason.ACCESS_DENIED, "EVT-BUS-0004");
            assertRejected(
                    () -> published.reschedule(NEXT_MONTH.plusSeconds(60), NOW, ZEYNEP),
                    Reason.ACCESS_DENIED,
                    "EVT-BUS-0004");
            assertRejected(() -> draft().publish(ZEYNEP), Reason.ACCESS_DENIED, "EVT-BUS-0004");
        }

        @Test
        void adminManagesEveryEvent() {
            assertThat(draft().publish(ADA).cancel(ADA).status()).isEqualTo(EventStatus.CANCELLED);
        }

        /** Sahibi olmayan biri hata mesajından etkinliğin durumunu öğrenemez: önce sahiplik denetlenir. */
        @Test
        void ownershipIsCheckedBeforeState() {
            Event cancelled = draft().cancel(ORHAN);

            assertRejected(() -> cancelled.cancel(ZEYNEP), Reason.ACCESS_DENIED, "EVT-BUS-0004");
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
}
