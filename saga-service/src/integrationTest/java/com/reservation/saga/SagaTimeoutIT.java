package com.reservation.saga;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.payment.PaymentEventType;
import com.reservation.events.saga.InventoryCommand;
import com.reservation.events.saga.PaymentCommand;
import com.reservation.events.saga.PaymentCommandType;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Zaman aşımı (ADR-0076): yanıt gelmezse saga vazgeçmez, şimdiki adımın komutunu yeniden gönderir; bekleme her denemede
 * iki katı. Bu testte adımın süresi 1 s, iş yarım saniyede bir çalışır: komut 1 s, sonra 2 s sonra yeniden gider.
 */
@SpringBootTest(properties = {"reservation.saga.step-timeout=1s", "reservation.saga.timeout-interval=500ms"})
@Import(SagaTopics.class)
class SagaTimeoutIT {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    SagaTopics.Participants participants;

    @Autowired
    JdbcClient jdbc;

    final String booking = UUID.randomUUID().toString();

    /** CHARGE'ın yanıtı gelmedi: aynı anahtarla yeniden gider (payment ikinci ödemeyi açmaz); yanıt gelince ilerler. */
    @Test
    void anUnansweredCommandIsResentUntilItIsAnswered() {
        participants.paymentRequested(booking, "key-" + booking);

        List<PaymentCommand> charges = participants.commands("payment.commands", booking, PaymentCommand.class, 3);

        assertThat(charges).hasSize(3);
        assertThat(charges).extracting(PaymentCommand::getType).containsOnly(PaymentCommandType.CHARGE);
        assertThat(charges)
                .extracting(
                        command -> Objects.requireNonNull(command.getCharge()).getRequestKey())
                .containsOnly("key-" + booking);
        // Yeniden gönderilen komut yeni bir mesaj: kimliği ayrı (outbox ve tüketicinin günlüğü), tekilliği anahtarda.
        assertThat(charges).extracting(PaymentCommand::getEventId).doesNotHaveDuplicates();
        assertThat(attempts()).isGreaterThanOrEqualTo(2);

        String payment = UUID.randomUUID().toString();
        participants.payment(booking, PaymentEventType.CAPTURED, payment, null);
        assertThat(participants.commands("inventory.commands", booking, InventoryCommand.class, 1))
                .hasSize(1);
        assertThat(jdbc.sql("select status from saga where booking_id = cast(:id as uuid)")
                        .param("id", booking)
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMING_SALE");
    }

    private int attempts() {
        return jdbc.sql("select attempts from saga where booking_id = cast(:id as uuid)")
                .param("id", booking)
                .query(Integer.class)
                .single();
    }
}
