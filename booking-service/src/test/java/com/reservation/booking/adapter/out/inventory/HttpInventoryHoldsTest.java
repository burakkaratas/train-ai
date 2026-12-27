package com.reservation.booking.adapter.out.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.domain.HeldItems;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class HttpInventoryHoldsTest {

    static final UUID HOLDER = UUID.randomUUID();
    static final UUID EVENT = UUID.randomUUID();
    static final UUID PROVIDER = UUID.randomUUID();
    static final Instant EXPIRES = Instant.parse("2026-12-18T10:10:00Z");

    final Client client = new Client();
    final HttpInventoryHolds holds = new HttpInventoryHolds(client);

    @Test
    void eachKindIsAskedAtItsOwnAddress() {
        UUID hold = UUID.randomUUID();
        UUID resource = UUID.randomUUID();

        HoldQuote quote = holds.quote(new HoldRef.Slot(EVENT, hold), HOLDER);
        holds.quote(new HoldRef.Quantity(EVENT, "SAHA", hold), HOLDER);
        holds.quote(new HoldRef.Range(resource, hold), HOLDER);

        assertThat(quote)
                .isEqualTo(new HoldQuote(hold, HOLDER, PROVIDER, Money.of(new BigDecimal("750.00"), "TRY"), EXPIRES));
        assertThat(client.calls)
                .containsExactly(
                        "slot " + EVENT + " " + hold + " " + HOLDER,
                        "quantity " + EVENT + " SAHA " + hold + " " + HOLDER,
                        "range " + resource + " " + hold + " " + HOLDER);
    }

    /** İçerik (ADR-0099) dolu alandan; eski inventory sürümünün yanıtında yok, teklif yine geçerli. */
    @Test
    void theItemsComeFromTheFieldOfTheKind() {
        assertThat(itemsQuoted()).isNull();
        client.from = EXPIRES;
        assertThat(itemsQuoted()).isNull();
        client.to = EXPIRES.plusSeconds(60);
        assertThat(itemsQuoted()).isEqualTo(new HeldItems.Range(EXPIRES, EXPIRES.plusSeconds(60)));
        client.quantity = 3;
        assertThat(itemsQuoted()).isEqualTo(new HeldItems.Quantity(3));
        client.slots = List.of(new InventoryClient.Slot("A", "1", 3));
        assertThat(itemsQuoted()).isEqualTo(new HeldItems.Slots(List.of(new HeldItems.SlotPosition("A", "1", 3))));
    }

    private @Nullable HeldItems itemsQuoted() {
        return holds.quote(new HoldRef.Slot(EVENT, UUID.randomUUID()), HOLDER).items();
    }

    @Test
    void knownInventoryCodesBecomeBookingDecisions() {
        for (String code : new String[] {"INV-BUS-0001", "INV-BUS-0006", "INV-BUS-0012"}) {
            rejected(404, code, Reason.NOT_FOUND, "BKG-BUS-0001");
        }
        rejected(409, "INV-BUS-0019", Reason.CONFLICT, "BKG-BUS-0002");
    }

    @Test
    void anythingElseStaysABadGateway() {
        passedOn(new RemoteError("inventory", 404, "PLT-API-0404", null));
        passedOn(new RemoteError("inventory", 409, "INV-BUS-0099", null));
        // Satışın kodları (ADR-0076: satışı saga komutla yapar) teklifte beklenmez.
        passedOn(new RemoteError("inventory", 409, "INV-BUS-0011", null));
        passedOn(new RemoteError("inventory", 200, "INV-BUS-0019", null));
        passedOn(new RemoteError("inventory", 500, "INV-BUS-0012", null));
        passedOn(new RemoteError("inventory", 404, null, null));
        ApiCallException unreachable =
                new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
        client.failure = unreachable;
        assertThatThrownBy(() -> holds.quote(new HoldRef.Slot(EVENT, UUID.randomUUID()), HOLDER))
                .isSameAs(unreachable);
    }

    private void rejected(int status, String code, Reason reason, String bookingCode) {
        client.failure = new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("inventory", status, code, null));
        assertThatThrownBy(() -> holds.quote(new HoldRef.Slot(EVENT, UUID.randomUUID()), HOLDER))
                .isInstanceOfSatisfying(BusinessException.class, failed -> {
                    assertThat(failed.code()).isEqualTo(bookingCode);
                    assertThat(failed.reason()).isEqualTo(reason);
                });
    }

    private void passedOn(RemoteError remote) {
        ApiCallException failure = new ApiCallException(PlatformErrorCodes.DOWNSTREAM_REJECTED, remote);
        client.failure = failure;
        assertThatThrownBy(() -> holds.quote(new HoldRef.Slot(EVENT, UUID.randomUUID()), HOLDER))
                .isSameAs(failure);
    }

    /** inventory'nin yerine: çağrıları yazar, teklif döner ya da verilen hatayı atar. */
    static class Client implements InventoryClient {

        final List<String> calls = new ArrayList<>();

        @Nullable
        ApiCallException failure;

        @Nullable
        List<Slot> slots;

        @Nullable
        Integer quantity;

        @Nullable
        Instant from;

        @Nullable
        Instant to;

        @Override
        public Quote slotHold(UUID eventId, UUID holdId, UUID holderId) {
            return answer("slot " + eventId + " " + holdId + " " + holderId, holdId, holderId);
        }

        @Override
        public Quote quantityHold(UUID eventId, String section, UUID holdId, UUID holderId) {
            return answer("quantity " + eventId + " " + section + " " + holdId + " " + holderId, holdId, holderId);
        }

        @Override
        public Quote rangeHold(UUID resourceId, UUID holdId, UUID holderId) {
            return answer("range " + resourceId + " " + holdId + " " + holderId, holdId, holderId);
        }

        private Quote answer(String call, UUID holdId, UUID holderId) {
            calls.add(call);
            ApiCallException thrown = failure;
            if (thrown != null) {
                throw thrown;
            }
            return new Quote(
                    holdId,
                    holderId,
                    PROVIDER,
                    new Price(new BigDecimal("750.00"), "TRY"),
                    EXPIRES,
                    slots,
                    quantity,
                    from,
                    to);
        }
    }
}
