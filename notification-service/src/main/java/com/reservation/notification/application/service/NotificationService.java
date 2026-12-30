package com.reservation.notification.application.service;

import com.reservation.notification.application.port.in.Notifications;
import com.reservation.notification.application.port.out.NoticeMailer;
import com.reservation.notification.application.port.out.ProcessedEvents;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.MembershipNotice;
import com.reservation.notification.domain.Notice;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Bildirim use case'i (ADR-0072).
 *
 * <p><b>Önce gönder, sonra kaydet.</b> Olay işlenmişse atlanır; değilse e-posta gönderilir, sonra olay işlenmiş sayılır.
 * Gönderim düşerse kayıt yazılmaz, yeniden deneme yeniden gönderir. Ters sıra (önce kayıt) düşen gönderimi bir daha
 * denemezdi: e-posta hiç gitmezdi. Bedeli: gönderimle kayıt arasında süreç ölürse aynı e-posta ikinci kez gider (en az
 * bir kez). İkisini tek işlemde tutmak SMTP beklenirken veritabanı bağlantısını tutardı (ADR-0033'ün dersi).
 */
@Service
class NotificationService implements Notifications {

    private static final Logger LOG = LoggerFactory.getLogger(NotificationService.class);

    private final ProcessedEvents processed;
    private final NoticeMailer mailer;
    private final Clock clock;

    NotificationService(ProcessedEvents processed, NoticeMailer mailer, Clock clock) {
        this.processed = processed;
        this.mailer = mailer;
        this.clock = clock;
    }

    @Override
    public void notify(Notice notice) {
        Subject subject = subject(notice);
        if (processed.contains(notice.eventId())) {
            LogEvents.event(LOG.atInfo(), "notification.duplicate", EventOutcome.SUCCESS)
                    .addKeyValue("event.id", notice.eventId())
                    .addKeyValue(subject.key(), subject.id())
                    .log("Event already notified, skipped");
            return;
        }
        String to = notice.email();
        if (to == null) {
            LogEvents.event(LOG.atInfo(), "notification.skip", EventOutcome.SUCCESS)
                    .addKeyValue("event.id", notice.eventId())
                    .addKeyValue(subject.key(), subject.id())
                    .log("Event has no recipient, nothing sent");
        } else {
            mailer.send(notice, to);
            LogEvents.event(LOG.atInfo(), "notification.send", EventOutcome.SUCCESS)
                    .addKeyValue("event.id", notice.eventId())
                    .addKeyValue(subject.key(), subject.id())
                    .addKeyValue("notification.type", subject.type())
                    .log("Notification sent");
        }
        processed.add(notice.eventId(), clock.instant());
    }

    /** Bildirimin konusu, loga yazıldığı biçimde. */
    private record Subject(String key, UUID id, String type) {}

    private static Subject subject(Notice notice) {
        return switch (notice) {
            case BookingNotice booking ->
                new Subject("booking.id", booking.bookingId(), booking.type().name());
            case MembershipNotice membership ->
                new Subject(
                        "membership.id",
                        membership.membershipId(),
                        membership.type().name());
        };
    }
}
