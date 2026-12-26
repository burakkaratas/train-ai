package com.reservation.saga.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.saga.BookingCommand;
import com.reservation.events.saga.BookingCommandType;
import com.reservation.events.saga.InventoryCommand;
import com.reservation.events.saga.PaymentCommand;
import com.reservation.events.saga.PaymentCommandType;
import com.reservation.events.saga.QuantityAllocation;
import com.reservation.events.saga.RangeAllocation;
import com.reservation.events.saga.SlotAllocation;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Command;
import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Komuttan Avro mesajına (ADR-0076); sözleşme testinin kapsamadığı ayrıntılar. */
class SagaCommandMapperTest {

    static final Instant AT = Instant.parse("2026-12-22T10:00:00Z");
    static final UUID ID = UUID.randomUUID();
    static final UUID PAYMENT = UUID.randomUUID();

    static BookingSnapshot booking(Allocation allocation, String amount) {
        return new BookingSnapshot(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal(amount),
                "TRY",
                "card",
                "k",
                allocation);
    }

    static Saga saga(BookingSnapshot booking) {
        return new Saga(UUID.randomUUID(), booking, SagaStatus.CHARGING, null, null, null, 0, AT, 0, AT, AT);
    }

    /** Tutar şemanın ölçeğine (2) getirilir: tam sayı tutar da kayıpsız yazılır. */
    @Test
    void aChargeCarriesTheAmountAtTheSchemasScale() {
        BookingSnapshot booking = booking(new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID()), "480");

        SagaCommandMapper.Message message =
                SagaCommandMapper.toMessage(saga(booking), new Command.Charge(booking), ID, AT);

        assertThat(message.topic()).isEqualTo(SagaCommandMapper.PAYMENT_TOPIC);
        PaymentCommand command = (PaymentCommand) message.record();
        assertThat(command.getType()).isEqualTo(PaymentCommandType.CHARGE);
        assertThat(command.getEventId()).isEqualTo(ID.toString());
        assertThat(command.getCharge()).isNotNull();
        assertThat(command.getCharge().getAmount().getAmount()).isEqualTo(new BigDecimal("480.00"));
        assertThat(command.getPaymentId()).isNull();
    }

    @Test
    void eachAllocationKindIsCarried() {
        UUID event = UUID.randomUUID();
        UUID hold = UUID.randomUUID();
        UUID resource = UUID.randomUUID();

        assertThat(allocation(new Allocation.Slot(event, hold)))
                .isEqualTo(new SlotAllocation(event.toString(), hold.toString()));
        assertThat(allocation(new Allocation.Quantity(event, "FLOOR", hold)))
                .isEqualTo(new QuantityAllocation(event.toString(), "FLOOR", hold.toString()));
        assertThat(allocation(new Allocation.Range(resource, hold)))
                .isEqualTo(new RangeAllocation(resource.toString(), hold.toString()));
    }

    /** booking'in komutları: yalnızca kendi alanı dolu (CONFIRM ve FAIL ödeme, REOPEN neden). */
    @Test
    void bookingCommandsCarryOnlyTheirOwnField() {
        BookingSnapshot booking = booking(new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID()), "1");

        BookingCommand confirm = bookingCommand(booking, new Command.ConfirmBooking(PAYMENT));
        BookingCommand reopen = bookingCommand(booking, new Command.ReopenBooking("INSUFFICIENT_FUNDS"));
        BookingCommand fail = bookingCommand(booking, new Command.FailBooking(PAYMENT));

        assertThat(confirm.getType()).isEqualTo(BookingCommandType.CONFIRM);
        assertThat(confirm.getReason()).isNull();
        assertThat(reopen.getType()).isEqualTo(BookingCommandType.REOPEN);
        assertThat(reopen.getPaymentId()).isNull();
        assertThat(fail.getType()).isEqualTo(BookingCommandType.FAIL);
        assertThat(fail.getPaymentId()).isEqualTo(PAYMENT.toString());
    }

    private static Object allocation(Allocation allocation) {
        BookingSnapshot booking = booking(allocation, "1");
        SagaCommandMapper.Message message =
                SagaCommandMapper.toMessage(saga(booking), new Command.ConfirmSale(booking, PAYMENT), ID, AT);
        assertThat(message.topic()).isEqualTo(SagaCommandMapper.INVENTORY_TOPIC);
        return ((InventoryCommand) message.record()).getAllocation();
    }

    private static BookingCommand bookingCommand(BookingSnapshot booking, Command command) {
        SagaCommandMapper.Message message = SagaCommandMapper.toMessage(saga(booking), command, ID, AT);
        assertThat(message.topic()).isEqualTo(SagaCommandMapper.BOOKING_TOPIC);
        return (BookingCommand) message.record();
    }
}
