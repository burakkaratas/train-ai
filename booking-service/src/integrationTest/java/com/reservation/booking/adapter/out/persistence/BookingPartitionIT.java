package com.reservation.booking.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.persistence.MonthlyPartitions;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * booking'in aylık partition'ları (ADR-0052): göç (V4) mevcut tabloyu içinde bulunulan ayın partition'ı yapar, platform
 * ({@link MonthlyPartitions}) sonraki üç ayı açar. Test veritabanı her çalıştırmada yeni: göç bu ay çalıştı.
 */
@SpringBootTest
class BookingPartitionIT {

    private static final UUID EVENT = UUID.fromString("019b2a00-0000-7000-8000-00000000b001");

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private MonthlyPartitions partitions;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> written = new ArrayList<>();

    @AfterEach
    void removeTheTestRows() {
        for (UUID id : written) {
            jdbc.update("delete from booking_hold where booking_id = ?", id);
            jdbc.update("delete from booking where id = ?", id);
        }
    }

    /** Ay ayın en küçük UUIDv7'sinden ötekine; ilk partition'ın alt sınırı yok (göçten önceki satırlar da onda). */
    @Test
    void theCurrentMonthAndThreeMoreArePartitions() {
        YearMonth current = YearMonth.now(ZoneOffset.UTC);
        List<String> expected = new ArrayList<>();
        for (int ahead = 0; ahead <= 3; ahead++) {
            YearMonth month = current.plusMonths(ahead);
            String from = ahead == 0 ? "MINVALUE" : "'" + MonthlyPartitions.lowerBound(month) + "'";
            expected.add("%s FOR VALUES FROM (%s) TO ('%s')"
                    .formatted(
                            MonthlyPartitions.partitionName("booking", month),
                            from,
                            MonthlyPartitions.lowerBound(month.plusMonths(1))));
        }

        assertThat(jdbc.queryForList("""
                select c.relname || ' ' || pg_get_expr(c.relpartbound, c.oid)
                  from pg_inherits i join pg_class c on c.oid = i.inhrelid
                 where i.inhparent = 'booking'::regclass
                 order by c.relname""", String.class)).containsExactlyElementsOf(expected);
    }

    /** Uygulama açılırken ve her gün çalışır: eksik ay yoksa hiçbir şey yapmaz. */
    @Test
    void maintenanceOpensNothingWhenEveryMonthIsThere() {
        assertThat(partitions.ensure()).isEmpty();
    }

    /**
     * Tutma başına tek rezervasyon bölünmemiş koruma tablosunda: iki rezervasyon iki ayrı ayın partition'ına düşse de
     * ikincisi yazılmaz. Kısıt bölünmüş tabloda olsaydı her partition yalnızca kendi içinde tekil olurdu.
     */
    @Test
    void aHoldHasOneBookingAcrossPartitions() {
        UUID hold = UUID.randomUUID();
        Booking thisMonth = booking(hold, Instant.now());
        Booking inTwoMonths =
                booking(hold, firstDayOf(YearMonth.now(ZoneOffset.UTC).plusMonths(2)));

        assertThat(bookings.insert(thisMonth)).isTrue();
        assertThat(bookings.insert(inTwoMonths)).isFalse();

        assertThat(bookings.findByHold(hold)).get().extracting(Booking::id).isEqualTo(thisMonth.id());
        assertThat(jdbc.queryForObject("select count(*) from booking where hold_id = ?", Integer.class, hold))
                .isEqualTo(1);
    }

    /** Default partition yok: açılmamış bir aya yazmak hata verir, satır yanlış yere düşmez. */
    @Test
    void aMonthWithoutAPartitionIsRejected() {
        Booking farAhead = booking(
                UUID.randomUUID(), firstDayOf(YearMonth.now(ZoneOffset.UTC).plusMonths(6)));

        assertThatThrownBy(() -> bookings.insert(farAhead))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("no partition of relation \"booking\" found for row");
        assertThat(jdbc.queryForObject(
                        "select count(*) from booking_hold where hold_id = ?",
                        Integer.class,
                        farAhead.hold().holdId()))
                .as("koruma satırı da geri alındı: iki tablo tek cümlede")
                .isZero();
    }

    private Booking booking(UUID hold, Instant at) {
        BookingId id = BookingId.newId(at.toEpochMilli());
        written.add(id.value());
        UUID customer = UUID.randomUUID();
        HoldQuote quote = new HoldQuote(
                hold,
                customer,
                UUID.randomUUID(),
                Money.of(new BigDecimal("10.00"), "EUR"),
                at.plus(Duration.ofMinutes(10)));
        return Booking.open(id, customer, Contact.NONE, new HoldRef.Slot(EVENT, hold), quote, at);
    }

    private static Instant firstDayOf(YearMonth month) {
        return month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC).plus(Duration.ofHours(12));
    }
}
