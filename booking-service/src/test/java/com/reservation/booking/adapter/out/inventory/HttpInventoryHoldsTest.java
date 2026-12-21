package com.reservation.booking.adapter.out.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    void eachKindIsSoldAtItsOwnAddressOnBehalfOfTheHolder() {
        UUID hold = UUID.randomUUID();
        UUID resource = UUID.randomUUID();

        holds.confirm(new HoldRef.Slot(EVENT, hold), HOLDER);
        holds.confirm(new HoldRef.Quantity(EVENT, "SAHA", hold), HOLDER);
        holds.confirm(new HoldRef.Range(resource, hold), HOLDER);

        assertThat(client.calls)
                .containsExactly(
                        "confirm slot " + EVENT + " " + hold + " " + HOLDER,
                        "confirm quantity " + EVENT + " SAHA " + hold + " " + HOLDER,
                        "confirm range " + resource + " " + hold + " " + HOLDER);
    }

    /** Satışın reddi de aynı çeviriden geçer: booking parayı iade edip edemeyeceğine buna bakarak karar verir. */
    @Test
    void aRejectedSaleBecomesABookingDecision() {
        client.failure = new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("inventory", 404, "INV-BUS-0012", null));

        assertThatThrownBy(() -> holds.confirm(new HoldRef.Range(UUID.randomUUID(), UUID.randomUUID()), HOLDER))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failed -> assertThat(failed.code()).isEqualTo("BKG-BUS-0001"));

        ApiCallException unreachable =
                new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
        client.failure = unreachable;
        assertThatThrownBy(() -> holds.confirm(new HoldRef.Slot(EVENT, UUID.randomUUID()), HOLDER))
                .isSameAs(unreachable);
    }

    @Test
    void knownInventoryCodesBecomeBookingDecisions() {
        for (String code : new String[] {"INV-BUS-0001", "INV-BUS-0006", "INV-BUS-0012"}) {
            rejected(404, code, Reason.NOT_FOUND, "BKG-BUS-0001");
        }
        rejected(409, "INV-BUS-0019", Reason.CONFLICT, "BKG-BUS-0002");
        rejected(409, "INV-BUS-0011", Reason.CONFLICT, "BKG-BUS-0006");
        rejected(409, "INV-BUS-0020", Reason.CONFLICT, "BKG-BUS-0006");
    }

    @Test
    void anythingElseStaysABadGateway() {
        passedOn(new RemoteError("inventory", 404, "PLT-API-0404", null));
        passedOn(new RemoteError("inventory", 409, "INV-BUS-0099", null));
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

        @Override
        public Sale confirmSlotHold(UUID eventId, UUID holdId, Confirmation body) {
            return sold("confirm slot " + eventId + " " + holdId + " " + body.holderId(), holdId);
        }

        @Override
        public Sale confirmQuantityHold(UUID eventId, String section, UUID holdId, Confirmation body) {
            return sold("confirm quantity " + eventId + " " + section + " " + holdId + " " + body.holderId(), holdId);
        }

        @Override
        public Sale confirmRangeHold(UUID resourceId, UUID holdId, Confirmation body) {
            return sold("confirm range " + resourceId + " " + holdId + " " + body.holderId(), holdId);
        }

        private Sale sold(String call, UUID holdId) {
            calls.add(call);
            ApiCallException thrown = failure;
            if (thrown != null) {
                throw thrown;
            }
            return new Sale(holdId, new Price(new BigDecimal("750.00"), "TRY"), EXPIRES);
        }

        private Quote answer(String call, UUID holdId, UUID holderId) {
            calls.add(call);
            ApiCallException thrown = failure;
            if (thrown != null) {
                throw thrown;
            }
            return new Quote(holdId, holderId, PROVIDER, new Price(new BigDecimal("750.00"), "TRY"), EXPIRES);
        }
    }
}
