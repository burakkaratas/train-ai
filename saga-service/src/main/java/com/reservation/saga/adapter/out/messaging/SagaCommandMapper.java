package com.reservation.saga.adapter.out.messaging;

import com.reservation.events.saga.BookingCommand;
import com.reservation.events.saga.BookingCommandType;
import com.reservation.events.saga.Charge;
import com.reservation.events.saga.InventoryCommand;
import com.reservation.events.saga.InventoryCommandType;
import com.reservation.events.saga.Money;
import com.reservation.events.saga.PaymentCommand;
import com.reservation.events.saga.PaymentCommandType;
import com.reservation.events.saga.QuantityAllocation;
import com.reservation.events.saga.RangeAllocation;
import com.reservation.events.saga.SlotAllocation;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Command;
import com.reservation.saga.domain.Saga;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;

/** Saga'nın komutu Avro mesajına (ADR-0076, ADR-0094): her komutun kendi topic'i ve türü. */
final class SagaCommandMapper {

    static final String PAYMENT_TOPIC = "payment.commands";
    static final String INVENTORY_TOPIC = "inventory.commands";
    static final String BOOKING_TOPIC = "booking.commands";

    /** Avro şemasındaki ölçek (decimal, scale 2). */
    private static final int AMOUNT_SCALE = 2;

    private SagaCommandMapper() {}

    /** Komutun gideceği topic ve mesajı. */
    record Message(String topic, SpecificRecord record) {}

    static Message toMessage(Saga saga, Command command, UUID commandId, Instant issuedAt) {
        String id = commandId.toString();
        String sagaId = saga.id().toString();
        String booking = saga.booking().bookingId().toString();
        return switch (command) {
            case Command.Charge(BookingSnapshot snapshot) ->
                new Message(
                        PAYMENT_TOPIC,
                        payment(id, PaymentCommandType.CHARGE, issuedAt, sagaId, booking)
                                .setCharge(charge(snapshot))
                                .build());
            case Command.Refund(UUID payment) ->
                new Message(
                        PAYMENT_TOPIC,
                        payment(id, PaymentCommandType.REFUND, issuedAt, sagaId, booking)
                                .setPaymentId(payment.toString())
                                .build());
            case Command.ConfirmSale(BookingSnapshot snapshot, UUID payment) ->
                new Message(
                        INVENTORY_TOPIC,
                        InventoryCommand.newBuilder()
                                .setEventId(id)
                                .setType(InventoryCommandType.CONFIRM_SALE)
                                .setIssuedAt(issuedAt)
                                .setSagaId(sagaId)
                                .setBookingId(booking)
                                .setCustomerId(snapshot.customerId().toString())
                                .setPaymentId(payment.toString())
                                .setAllocation(allocation(snapshot.allocation()))
                                .build());
            case Command.ReleaseSale(BookingSnapshot snapshot, UUID payment, String reason) ->
                new Message(
                        INVENTORY_TOPIC,
                        InventoryCommand.newBuilder()
                                .setEventId(id)
                                .setType(InventoryCommandType.RELEASE_SALE)
                                .setIssuedAt(issuedAt)
                                .setSagaId(sagaId)
                                .setBookingId(booking)
                                .setCustomerId(snapshot.customerId().toString())
                                .setPaymentId(payment.toString())
                                .setAllocation(allocation(snapshot.allocation()))
                                .setReason(reason)
                                .build());
            case Command.ConfirmBooking(UUID payment) ->
                new Message(
                        BOOKING_TOPIC,
                        booking(id, BookingCommandType.CONFIRM, issuedAt, sagaId, booking)
                                .setPaymentId(payment.toString())
                                .build());
            case Command.ReopenBooking(String reason) ->
                new Message(
                        BOOKING_TOPIC,
                        booking(id, BookingCommandType.REOPEN, issuedAt, sagaId, booking)
                                .setReason(reason)
                                .build());
            case Command.FailBooking(UUID payment) ->
                new Message(
                        BOOKING_TOPIC,
                        booking(id, BookingCommandType.FAIL, issuedAt, sagaId, booking)
                                .setPaymentId(payment.toString())
                                .build());
            case Command.CancelBooking(UUID payment) ->
                new Message(
                        BOOKING_TOPIC,
                        booking(id, BookingCommandType.CANCEL, issuedAt, sagaId, booking)
                                .setPaymentId(payment.toString())
                                .build());
            case Command.KeepBooking(String reason) ->
                new Message(
                        BOOKING_TOPIC,
                        booking(id, BookingCommandType.KEEP, issuedAt, sagaId, booking)
                                .setReason(reason)
                                .build());
        };
    }

    private static PaymentCommand.Builder payment(
            String id, PaymentCommandType type, Instant issuedAt, String sagaId, String booking) {
        return PaymentCommand.newBuilder()
                .setEventId(id)
                .setType(type)
                .setIssuedAt(issuedAt)
                .setSagaId(sagaId)
                .setBookingId(booking)
                .setCharge(null)
                .setPaymentId(null);
    }

    private static BookingCommand.Builder booking(
            String id, BookingCommandType type, Instant issuedAt, String sagaId, String booking) {
        return BookingCommand.newBuilder()
                .setEventId(id)
                .setType(type)
                .setIssuedAt(issuedAt)
                .setSagaId(sagaId)
                .setBookingId(booking)
                .setPaymentId(null)
                .setReason(null);
    }

    private static Charge charge(BookingSnapshot booking) {
        return Charge.newBuilder()
                .setCustomerId(booking.customerId().toString())
                .setProviderId(booking.providerId().toString())
                .setAmount(new Money(
                        booking.amount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY), booking.currency()))
                // Ödeme saga'sının görüntüsünde yöntem her zaman var; iptal saga'sı CHARGE göndermez.
                .setMethod(Objects.requireNonNull(booking.method()))
                .setRequestKey(booking.requestKey())
                .build();
    }

    private static Object allocation(Allocation allocation) {
        return switch (allocation) {
            case Allocation.Slot slot ->
                new SlotAllocation(slot.eventId().toString(), slot.holdId().toString());
            case Allocation.Quantity quantity ->
                new QuantityAllocation(
                        quantity.eventId().toString(),
                        quantity.section(),
                        quantity.holdId().toString());
            case Allocation.Range range ->
                new RangeAllocation(
                        range.resourceId().toString(), range.holdId().toString());
        };
    }
}
