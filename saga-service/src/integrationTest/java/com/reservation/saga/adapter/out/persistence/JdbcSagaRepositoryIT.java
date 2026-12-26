package com.reservation.saga.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.saga.application.port.out.SagaRepository;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Reply;
import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import com.reservation.saga.domain.UuidV7;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Saga'nın satırı gerçek PostgreSQL'de (ADR-0076): anahtar ve etkin rezervasyon tekil, güncelleme sürümle koşullu,
 * süresi geçenler kısmi indeksle, üç ayırma türü geri okunur; iptal saga'sı yöntemsiz (ADR-0094). Satırlar her testte yeni kimliklerle; tablo paylaşılır.
 */
@SpringBootTest
class JdbcSagaRepositoryIT {

    // Veritabanı mikrosaniye saklar.
    static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    SagaRepository sagas;

    @Autowired
    JdbcClient jdbc;

    static BookingSnapshot booking(Allocation allocation) {
        return new BookingSnapshot(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("480.00"),
                "TRY",
                "card",
                "key-" + UUID.randomUUID(),
                allocation);
    }

    static Saga started(BookingSnapshot booking) {
        return Saga.start(UuidV7.generate(NOW.toEpochMilli()), booking, NOW, TIMEOUT)
                .saga();
    }

    @Test
    void eachAllocationKindIsReadBack() {
        for (Allocation allocation : List.of(
                new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID()),
                new Allocation.Quantity(UUID.randomUUID(), "FLOOR", UUID.randomUUID()),
                new Allocation.Range(UUID.randomUUID(), UUID.randomUUID()))) {
            Saga saga = started(booking(allocation));

            assertThat(sagas.insert(saga)).isTrue();

            assertThat(sagas.findActive(saga.booking().bookingId())).contains(saga);
        }
    }

    /** Aynı istek ikinci kez: yazılmaz. Rezervasyonun etkin saga'sı varken başka anahtarla da yazılmaz. */
    @Test
    void theRequestKeyAndTheActiveBookingAreUnique() {
        BookingSnapshot booking = booking(new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID()));
        BookingSnapshot sameBookingOtherKey = new BookingSnapshot(
                booking.bookingId(),
                booking.customerId(),
                booking.providerId(),
                booking.amount(),
                booking.currency(),
                booking.method(),
                "key-" + UUID.randomUUID(),
                booking.allocation());

        assertThat(sagas.insert(started(booking))).isTrue();
        assertThat(sagas.insert(started(booking))).isFalse();
        assertThat(sagas.insert(started(sameBookingOtherKey))).isFalse();
    }

    /** Biten saga rezervasyonu bırakır: müşteri yeni anahtarla yeniden öder, yeni saga açılır. */
    @Test
    void anEndedSagaFreesTheBooking() {
        BookingSnapshot booking = booking(new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID()));
        Saga first = started(booking);
        sagas.insert(first);
        Saga declined =
                first.on(new Reply.Declined("x"), NOW, TIMEOUT).orElseThrow().saga();
        assertThat(sagas.update(declined, first.version())).isTrue();
        BookingSnapshot again = new BookingSnapshot(
                booking.bookingId(),
                booking.customerId(),
                booking.providerId(),
                booking.amount(),
                booking.currency(),
                booking.method(),
                "key-" + UUID.randomUUID(),
                booking.allocation());

        assertThat(sagas.findActive(booking.bookingId())).isEmpty();
        assertThat(sagas.insert(started(again))).isTrue();
    }

    /**
     * İptal saga'sı (ADR-0094, V2): yöntemsiz, nedeniyle; rezervasyonun ödeme saga'sı sürerken açılmaz (etkin tekilliği),
     * bitince açılır ve geri okunur; aynı anahtar ikinci kez yazılmaz.
     */
    @Test
    void aCancellationSagaWaitsForThePaymentSagaAndIsReadBack() {
        BookingSnapshot booking = booking(new Allocation.Range(UUID.randomUUID(), UUID.randomUUID()));
        Saga payment = started(booking);
        sagas.insert(payment);
        UUID paymentId = UUID.randomUUID();
        BookingSnapshot request = new BookingSnapshot(
                booking.bookingId(),
                booking.customerId(),
                booking.providerId(),
                booking.amount(),
                booking.currency(),
                null,
                "cancel:" + booking.bookingId() + ":4",
                booking.allocation());
        Saga cancellation = Saga.startCancellation(
                        UuidV7.generate(NOW.toEpochMilli()), request, paymentId, "CUSTOMER", NOW, TIMEOUT)
                .saga();

        assertThat(sagas.insert(cancellation)).isFalse();
        Saga captured = payment.on(new Reply.Captured(paymentId), NOW, TIMEOUT)
                .orElseThrow()
                .saga();
        Saga confirmed = captured.on(new Reply.Sold(paymentId), NOW, TIMEOUT)
                .orElseThrow()
                .saga();
        assertThat(sagas.update(captured, payment.version())).isTrue();
        assertThat(sagas.update(confirmed, captured.version())).isTrue();

        assertThat(sagas.insert(cancellation)).isTrue();
        assertThat(sagas.insert(cancellation)).isFalse();
        assertThat(sagas.findActive(booking.bookingId())).contains(cancellation);
        assertThat(cancellation.booking().method()).isNull();
        assertThat(cancellation.cancellation()).isEqualTo("CUSTOMER");
        assertThat(cancellation.status()).isEqualTo(SagaStatus.RELEASING_SALE);
    }

    /** Güncelleme koşullu: eski sürümle yazan kaybeder. */
    @Test
    void anUpdateWithAStaleVersionIsRefused() {
        Saga saga = started(booking(new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID())));
        sagas.insert(saga);
        UUID payment = UUID.randomUUID();
        Saga captured =
                saga.on(new Reply.Captured(payment), NOW, TIMEOUT).orElseThrow().saga();

        assertThat(sagas.update(captured, saga.version())).isTrue();
        assertThat(sagas.update(captured, saga.version())).isFalse();
        assertThat(sagas.findActive(saga.booking().bookingId())).contains(captured);
    }

    /**
     * Süresi geçen sürmekte saga'lar, en eski son tarih önce; geçmeyen gelmez. Son tarihler gelecekte: çalışan zaman aşımı
     * işi bu satırlara dokunmaz. Tablo paylaşıldığı için yalnızca bu testin satırlarına bakılır.
     */
    @Test
    void overdueSagasComeOldestFirst() {
        Instant future = Instant.parse("2100-01-01T00:00:00Z");
        Saga older = Saga.start(UUID.randomUUID(), booking(slot()), future, Duration.ofSeconds(1))
                .saga();
        Saga newer = Saga.start(UUID.randomUUID(), booking(slot()), future, Duration.ofSeconds(2))
                .saga();
        Saga notDue = Saga.start(UUID.randomUUID(), booking(slot()), future, Duration.ofHours(1))
                .saga();
        sagas.insert(newer);
        sagas.insert(older);
        sagas.insert(notDue);
        List<UUID> mine = List.of(older.id(), newer.id(), notDue.id());

        List<Saga> overdue = sagas.findOverdue(future.plusSeconds(10), 10_000);

        assertThat(overdue).extracting(Saga::id).filteredOn(mine::contains).containsExactly(older.id(), newer.id());
        assertThat(sagas.findOverdue(future.plusSeconds(10), 1)).hasSize(1);
    }

    @Test
    void stepsAreLogged() {
        Saga saga = started(booking(slot()));
        sagas.insert(saga);

        sagas.recordStep(saga, null, "Charge", NOW);
        sagas.recordStep(saga, SagaStatus.CHARGING, "ConfirmSale", NOW);

        assertThat(jdbc.sql("""
                        select coalesce(from_status, '-') || ' ' || to_status || ' ' || command from saga_step
                         where saga_id = :id order by id""").param("id", saga.id()).query(String.class).list())
                .containsExactly("- CHARGING Charge", "CHARGING CHARGING ConfirmSale");
    }

    private static Allocation slot() {
        return new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID());
    }
}
