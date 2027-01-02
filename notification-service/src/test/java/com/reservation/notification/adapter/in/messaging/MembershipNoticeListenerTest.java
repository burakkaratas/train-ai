package com.reservation.notification.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.membership.MembershipNoticeEvent;
import com.reservation.events.membership.MembershipNoticeType;
import com.reservation.notification.domain.MembershipNotice;
import com.reservation.notification.domain.Notice;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Alanların eşlemesi sözleşme testinde; burada her tür ve tanınmayan tür. */
class MembershipNoticeListenerTest {

    private static final UUID CUSTOMER = UUID.randomUUID();

    private final List<Notice> notices = new ArrayList<>();
    private final MembershipNoticeListener listener = new MembershipNoticeListener(notices::add);

    /** Tanınmayan tür (membership yeni bir bildirim ekledi) hata değildir: atlanır. */
    @ParameterizedTest
    @EnumSource(MembershipNoticeType.class)
    void everyKnownTypeIsNotified(MembershipNoticeType type) {
        listener.on(event(type, CUSTOMER.toString()));

        if (type == MembershipNoticeType.UNKNOWN) {
            assertThat(notices).isEmpty();
        } else {
            assertThat(notices).singleElement().isInstanceOfSatisfying(MembershipNotice.class, notice -> {
                assertThat(notice.type().name()).isEqualTo(type.name());
                assertThat(notice.customerId()).isEqualTo(CUSTOMER);
            });
        }
    }

    /** step-15.8'den önce yazılmış mesajda müşteri yok: alıcı bulunamaz, dinleyici düşmez (ADR-0108). */
    @Test
    void aNoticeWithoutACustomerIsSkipped() {
        listener.on(event(MembershipNoticeType.WELCOME, null));

        assertThat(notices).isEmpty();
    }

    private static MembershipNoticeEvent event(MembershipNoticeType type, @Nullable String customerId) {
        return MembershipNoticeEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(Instant.EPOCH)
                .setMembershipId(UUID.randomUUID().toString())
                .setPlanName("Altın")
                .setAmount(new BigDecimal("100.00"))
                .setCurrency("TRY")
                .setValidUntil(Instant.EPOCH)
                .setPayBy(Instant.EPOCH)
                .setCustomerId(customerId)
                .build();
    }
}
