package com.ticketing.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Domain testi: düz Java, Spring yok, milisaniyeler içinde çalışır (ADR-0006, ADR-0010). */
class EventTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final Instant NEXT_MONTH = NOW.plus(Duration.ofDays(30));

    static final Requester ORHAN = Requester.user(UUID.fromString("11111111-1111-4111-8111-111111111111"));
    static final Requester ZEYNEP = Requester.user(UUID.fromString("22222222-2222-4222-8222-222222222222"));
    static final Requester ADA = Requester.administrator(UUID.fromString("33333333-3333-4333-8333-333333333333"));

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

    @Test
    void eventMustStartInTheFuture() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Event.draft(EventId.newId(0), ORHAN.asOrganizer(), "Konser", "Ankara", NOW, 500, NOW))
                .withMessageContaining("gelecekte");
    }

    @Test
    void capacityMustBePositive() {
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        Event.draft(EventId.newId(0), ORHAN.asOrganizer(), "Konser", "Ankara", NEXT_MONTH, 0, NOW));
    }

    @Test
    void draftCanBePublishedOnce() {
        Event published = draft().publish(ORHAN);

        assertThat(published.status()).isEqualTo(EventStatus.PUBLISHED);
        assertThatIllegalStateException().isThrownBy(() -> published.publish(ORHAN));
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
        assertThatIllegalStateException().isThrownBy(() -> cancelled.cancel(ORHAN));
        assertThatIllegalStateException()
                .isThrownBy(() -> cancelled.reschedule(NEXT_MONTH.plusSeconds(60), NOW, ORHAN));
    }

    @Test
    void rescheduleKeepsStatusAndRequiresFuture() {
        Event published = draft().publish(ORHAN);
        Instant later = NEXT_MONTH.plus(Duration.ofDays(7));

        assertThat(published.reschedule(later, NOW, ORHAN))
                .extracting(Event::startsAt, Event::status)
                .containsExactly(later, EventStatus.PUBLISHED);
        assertThatIllegalArgumentException().isThrownBy(() -> published.reschedule(NOW.minusSeconds(1), NOW, ORHAN));
    }

    /** ADR-0014: etkinliği sahibi ve yönetici yönetir; taslağı sadece onlar görür. */
    @Nested
    class Ownership {

        @Test
        void anotherOrganizerCannotManageTheEvent() {
            Event published = draft().publish(ORHAN);

            assertThatThrownBy(() -> published.cancel(ZEYNEP)).isInstanceOf(SecurityException.class);
            assertThatThrownBy(() -> published.reschedule(NEXT_MONTH.plusSeconds(60), NOW, ZEYNEP))
                    .isInstanceOf(SecurityException.class);
            assertThatThrownBy(() -> draft().publish(ZEYNEP)).isInstanceOf(SecurityException.class);
        }

        @Test
        void adminManagesEveryEvent() {
            assertThat(draft().publish(ADA).cancel(ADA).status()).isEqualTo(EventStatus.CANCELLED);
        }

        /** Sahibi olmayan biri hata mesajından etkinliğin durumunu öğrenemez: önce sahiplik denetlenir. */
        @Test
        void ownershipIsCheckedBeforeState() {
            Event cancelled = draft().cancel(ORHAN);

            assertThatThrownBy(() -> cancelled.cancel(ZEYNEP)).isInstanceOf(SecurityException.class);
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
