package com.ticketing.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Domain testi: düz Java, Spring yok, milisaniyeler içinde çalışır (ADR-0006, ADR-0010). */
class EventTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final Instant NEXT_MONTH = NOW.plus(Duration.ofDays(30));

    static Event draft() {
        return Event.draft(EventId.newId(NOW.toEpochMilli()), "Konser", "Ankara Arena", NEXT_MONTH, 500, NOW);
    }

    @Test
    void newEventIsDraft() {
        assertThat(draft().status()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    void eventMustStartInTheFuture() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Event.draft(EventId.newId(0), "Konser", "Ankara", NOW, 500, NOW))
                .withMessageContaining("gelecekte");
    }

    @Test
    void capacityMustBePositive() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Event.draft(EventId.newId(0), "Konser", "Ankara", NEXT_MONTH, 0, NOW));
    }

    @Test
    void draftCanBePublishedOnce() {
        Event published = draft().publish();

        assertThat(published.status()).isEqualTo(EventStatus.PUBLISHED);
        assertThatIllegalStateException().isThrownBy(published::publish);
    }

    @Test
    void commandsReturnNewInstanceAndLeaveOriginalUnchanged() {
        Event original = draft();

        Event published = original.publish();

        assertThat(original.status()).isEqualTo(EventStatus.DRAFT);
        assertThat(published).isNotSameAs(original);
    }

    @Test
    void cancelledEventCannotBeChanged() {
        Event cancelled = draft().publish().cancel();

        assertThat(cancelled.status()).isEqualTo(EventStatus.CANCELLED);
        assertThatIllegalStateException().isThrownBy(cancelled::cancel);
        assertThatIllegalStateException().isThrownBy(() -> cancelled.reschedule(NEXT_MONTH.plusSeconds(60), NOW));
    }

    @Test
    void rescheduleKeepsStatusAndRequiresFuture() {
        Event published = draft().publish();
        Instant later = NEXT_MONTH.plus(Duration.ofDays(7));

        assertThat(published.reschedule(later, NOW))
                .extracting(Event::startsAt, Event::status)
                .containsExactly(later, EventStatus.PUBLISHED);
        assertThatIllegalArgumentException().isThrownBy(() -> published.reschedule(NOW.minusSeconds(1), NOW));
    }
}
