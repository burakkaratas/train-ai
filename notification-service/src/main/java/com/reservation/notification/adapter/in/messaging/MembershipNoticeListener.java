package com.reservation.notification.adapter.in.messaging;

import com.reservation.events.membership.MembershipNoticeEvent;
import com.reservation.notification.application.port.in.Notifications;
import com.reservation.notification.domain.MembershipNotice;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import java.util.Currency;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code membership-notice.events}'in dinleyicisi (ADR-0106). Yeniden deneme ve DLT {@link BookingEventListener}'daki gibi;
 * tanınmayan tür ({@code UNKNOWN}: membership yeni bir bildirim ekledi) atlanır. Müşterisi olmayan mesaj step-15.8'den
 * önce yazılmıştır: alıcısı bulunamaz, uyarıyla atlanır (ADR-0108).
 */
@Component
class MembershipNoticeListener {

    static final String TOPIC = "membership-notice.events";

    private static final Logger LOG = LoggerFactory.getLogger(MembershipNoticeListener.class);

    private final Notifications notifications;

    MembershipNoticeListener(Notifications notifications) {
        this.notifications = notifications;
    }

    @KafkaListener(topics = TOPIC)
    void on(MembershipNoticeEvent event) {
        MembershipNotice.Type type = type(event);
        if (type == null) {
            LogEvents.event(LOG.atInfo(), "notification.skip", EventOutcome.SUCCESS)
                    .addKeyValue("event.id", event.getEventId())
                    .log("Unknown membership notice type, skipped");
            return;
        }
        String customerId = event.getCustomerId();
        if (customerId == null) {
            LogEvents.event(LOG.atWarn(), "notification.skip", EventOutcome.FAILURE)
                    .addKeyValue("event.id", event.getEventId())
                    .log("Membership notice without a customer, skipped");
            return;
        }
        notifications.notify(new MembershipNotice(
                UUID.fromString(event.getEventId()),
                type,
                UUID.fromString(event.getMembershipId()),
                UUID.fromString(customerId),
                event.getPlanName(),
                event.getAmount(),
                Currency.getInstance(event.getCurrency()),
                event.getValidUntil(),
                event.getPayBy()));
    }

    private static MembershipNotice.@Nullable Type type(MembershipNoticeEvent event) {
        return switch (event.getType()) {
            case WELCOME -> MembershipNotice.Type.WELCOME;
            case RENEWAL_REMINDER -> MembershipNotice.Type.RENEWAL_REMINDER;
            case PAYMENT_FAILED -> MembershipNotice.Type.PAYMENT_FAILED;
            case EXPIRED -> MembershipNotice.Type.EXPIRED;
            case UNKNOWN -> null;
        };
    }
}
