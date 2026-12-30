package com.reservation.notification.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.notification.application.port.out.NoticeMailer;
import com.reservation.notification.application.port.out.ProcessedEvents;
import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.MembershipNotice;
import com.reservation.notification.domain.Notice;
import com.reservation.notification.domain.NoticeType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Önce gönder, sonra kaydet (ADR-0072): tekrar gelen olay ikinci e-postayı göndermez, düşen gönderim kaydedilmez. */
class NotificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

    private final Map<UUID, Instant> processed = new HashMap<>();
    private final List<String> sent = new ArrayList<>();
    private boolean smtpDown;

    private final NotificationService service = new NotificationService(
            new ProcessedEvents() {
                @Override
                public boolean contains(UUID eventId) {
                    return processed.containsKey(eventId);
                }

                @Override
                public void add(UUID eventId, Instant at) {
                    processed.putIfAbsent(eventId, at);
                }

                @Override
                public int purgeBefore(Instant before) {
                    throw new UnsupportedOperationException();
                }
            },
            new NoticeMailer() {
                @Override
                public void send(Notice notice, String to) {
                    if (smtpDown) {
                        throw new IllegalStateException("SMTP down");
                    }
                    sent.add(to + " "
                            + switch (notice) {
                                case BookingNotice booking -> booking.type();
                                case MembershipNotice membership -> membership.type();
                            });
                }
            },
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theNoticeIsSentAndTheEventMarkedProcessed() {
        BookingNotice notice = notice("ayse@reservation.test");

        service.notify(notice);

        assertThat(sent).containsExactly("ayse@reservation.test CREATED");
        assertThat(processed).containsEntry(notice.eventId(), NOW);
    }

    @Test
    void theSameEventTwiceSendsOneMail() {
        BookingNotice notice = notice("ayse@reservation.test");

        service.notify(notice);
        service.notify(notice);

        assertThat(sent).hasSize(1);
    }

    /** Üyelik bildirimi aynı yoldan: bir kez gider, tekrarı atlanır (ADR-0106). */
    @Test
    void aMembershipNoticeIsSentOnce() {
        MembershipNotice notice = new MembershipNotice(
                UUID.randomUUID(),
                MembershipNotice.Type.WELCOME,
                UUID.randomUUID(),
                "Altın",
                new BigDecimal("149.90"),
                Currency.getInstance("TRY"),
                NOW,
                NOW,
                "ayse@reservation.test",
                Locale.ENGLISH);

        service.notify(notice);
        service.notify(notice);

        assertThat(sent).containsExactly("ayse@reservation.test WELCOME");
        assertThat(notice.toString()).contains("WELCOME", "***").doesNotContain("ayse@");
    }

    @Test
    void aNoticeWithoutARecipientIsNotSentButProcessed() {
        BookingNotice notice = notice(null);

        service.notify(notice);

        assertThat(sent).isEmpty();
        assertThat(processed).containsKey(notice.eventId());
    }

    @Test
    void aFailedSendIsNotMarkedSoTheRetrySendsIt() {
        BookingNotice notice = notice("ayse@reservation.test");
        smtpDown = true;

        assertThatThrownBy(() -> service.notify(notice)).hasMessage("SMTP down");
        assertThat(processed).isEmpty();

        smtpDown = false;
        service.notify(notice);
        assertThat(sent).containsExactly("ayse@reservation.test CREATED");
    }

    private static BookingNotice notice(@Nullable String email) {
        return new BookingNotice(
                UUID.randomUUID(),
                NoticeType.CREATED,
                UUID.randomUUID(),
                new Allocation.Slot(UUID.randomUUID()),
                new BigDecimal("250.00"),
                Currency.getInstance("TRY"),
                NOW.plusSeconds(600),
                email,
                Locale.forLanguageTag("tr"),
                null);
    }
}
