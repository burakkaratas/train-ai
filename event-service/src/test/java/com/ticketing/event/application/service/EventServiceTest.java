package com.ticketing.event.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.event.adapter.out.memory.InMemoryEventRepository;
import com.ticketing.event.application.port.in.EventCommands.CreateEventCommand;
import com.ticketing.event.application.port.in.EventQueries.EventPage;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventStatus;
import com.ticketing.event.domain.Requester;
import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/**
 * Use case testi: gerçek servis + bellek içi depo (fake) + sabit saat. Mockito yok: davranışı test ediyoruz,
 * hangi metodun çağrıldığını değil. Hexagonal yapının faydası: çıkış portu kolayca bir sahtesiyle değiştirilir.
 */
class EventServiceTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    static final Requester ORHAN = Requester.user(UUID.fromString("11111111-1111-4111-8111-111111111111"));
    static final Requester ZEYNEP = Requester.user(UUID.fromString("22222222-2222-4222-8222-222222222222"));
    static final Requester AYSE = Requester.user(UUID.fromString("44444444-4444-4444-8444-444444444444"));

    static void assertRejected(ThrowingCallable call, Reason reason, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, rejected -> {
            assertThat(rejected.reason()).isEqualTo(reason);
            assertThat(rejected.code()).isEqualTo(code);
        });
    }

    final EventService service = new EventService(new InMemoryEventRepository(), Clock.fixed(NOW, ZoneOffset.UTC));

    Event create(String name, Requester organizer) {
        return service.create(new CreateEventCommand(name, "Ankara", NOW.plus(Duration.ofDays(10)), 100), organizer);
    }

    @Test
    void createdEventIsStoredAsDraftOwnedByTheCreator() {
        Event created = create("Konser", ORHAN);

        assertThat(service.get(created.id(), ORHAN)).isEqualTo(created);
        assertThat(created.status()).isEqualTo(EventStatus.DRAFT);
        assertThat(created.organizerId()).isEqualTo(ORHAN.asOrganizer());
    }

    @Test
    void commandsAreApplied() {
        EventId id = create("Konser", ORHAN).id();

        service.publish(id, ORHAN);
        Event cancelled = service.cancel(id, ORHAN);

        assertThat(cancelled.status()).isEqualTo(EventStatus.CANCELLED);
        assertThat(service.get(id, ORHAN)).isEqualTo(cancelled);
    }

    @Test
    void unknownEventIsReported() {
        assertRejected(() -> service.publish(EventId.newId(0), ORHAN), Reason.NOT_FOUND, "EVT-BUS-0001");
    }

    /** Başkasının taslağı yok gibidir (404); yayınlanmış ama başkasının etkinliği reddedilir (403). */
    @Test
    void foreignDraftIsNotFoundButForeignPublishedEventIsForbidden() {
        EventId id = create("Konser", ORHAN).id();

        assertRejected(() -> service.get(id, ZEYNEP), Reason.NOT_FOUND, "EVT-BUS-0001");
        assertRejected(() -> service.publish(id, ZEYNEP), Reason.NOT_FOUND, "EVT-BUS-0001");

        service.publish(id, ORHAN);

        assertThat(service.get(id, ZEYNEP).status()).isEqualTo(EventStatus.PUBLISHED);
        assertRejected(() -> service.cancel(id, ZEYNEP), Reason.ACCESS_DENIED, "EVT-BUS-0004");
    }

    @Test
    void listIsPagedWithCursor() {
        for (int i = 1; i <= 5; i++) {
            create("Etkinlik " + i, ORHAN);
        }

        EventPage first = service.list(null, 2, ORHAN);
        EventPage second = service.list(first.next(), 2, ORHAN);
        EventPage last = service.list(second.next(), 2, ORHAN);

        assertThat(first.items()).hasSize(2);
        assertThat(second.items()).hasSize(2);
        assertThat(last.items()).hasSize(1);
        assertThat(last.next()).isNull();
        assertThat(first.items()).doesNotContainAnyElementsOf(second.items());
    }

    /** Görünürlük filtresi sayfalamadan önce uygulanır: başkasının taslakları sayfada yer kaplamaz. */
    @Test
    void listShowsOnlyVisibleEventsAndKeepsPagesFull() {
        EventId published = create("Yayında", ORHAN).id();
        service.publish(published, ORHAN);
        for (int i = 1; i <= 3; i++) {
            create("Taslak " + i, ORHAN);
        }
        EventId zeynepsDraft = create("Zeynep'in taslağı", ZEYNEP).id();

        assertThat(service.list(null, 10, AYSE).items()).extracting(Event::id).containsExactly(published);
        assertThat(service.list(null, 10, ZEYNEP).items())
                .extracting(Event::id)
                // Sıra değil küme: sabit saatte kimlikler aynı milisaniyede üretilir ve UUID v7, aynı milisaniyedeki
                // kimliklerin sırasını rastgele bitlere bırakır (bkz. InMemoryEventRepository).
                .containsExactlyInAnyOrder(published, zeynepsDraft);
        assertThat(service.list(null, 2, ORHAN).items()).hasSize(2);
    }
}
