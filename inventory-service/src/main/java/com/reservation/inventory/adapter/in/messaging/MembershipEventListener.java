package com.reservation.inventory.adapter.in.messaging;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.inventory.application.port.in.MembershipCopies;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.ProviderId;
import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code membership.events}: üyeliğin son hâli yerel kopyaya (ADR-0105). Duruma bakılmaz, avantajı {@code validUntil}
 * bitirir; bu yüzden tanınmayan durum da işlenir.
 *
 * <p>Boş değer silme mesajıdır (tombstone, ADR-0109): anahtardaki üyelik kopyadan silinir. Okunamayan olayın değeri de
 * boştur ama buraya gelmez: Spring Kafka başlıktaki hatayı görüp kaydı DLT'ye yollar.
 */
@Component
class MembershipEventListener {

    static final String TOPIC = "membership.events";

    private final MembershipCopies memberships;

    MembershipEventListener(MembershipCopies memberships) {
        this.memberships = memberships;
    }

    @KafkaListener(topics = TOPIC)
    void on(ConsumerRecord<String, @Nullable MembershipEvent> message) {
        MembershipEvent event = message.value();
        if (event == null) {
            memberships.remove(UUID.fromString(message.key()));
        } else {
            memberships.apply(membership(event));
        }
    }

    static Membership membership(MembershipEvent event) {
        return new Membership(
                UUID.fromString(event.getMembershipId()),
                UUID.fromString(event.getCustomerId()),
                new ProviderId(UUID.fromString(event.getProviderId())),
                event.getVersion(),
                new MemberBenefits(
                        event.getDiscountPercent(),
                        Duration.ofHours(event.getEarlyAccessHours()),
                        event.getMaxOpenHolds()),
                event.getValidUntil());
    }
}
