package com.reservation.booking.adapter.out.persistence;

import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.CancellationReason;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HeldItems;
import com.reservation.booking.domain.HoldKind;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.booking.domain.StatusTotal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link BookingRepository} portunun PostgreSQL gerçekleştirimi: {@code booking} tablosu, düz SQL ile (ADR-0046).
 *
 * <p><b>Partition (ADR-0052).</b> {@code booking} kimliğe (UUIDv7) göre aylık partition'lara bölünmüş. Tutma başına tek
 * rezervasyon kuralı bölünmemiş {@code booking_hold} tablosunda: bölünmüş tablonun tekil kısıtı partition anahtarını
 * içermek zorunda. Yazma iki tabloya tek cümlede ({@code with ... insert}); tutmayla okuma koruma tablosundan kimliğe,
 * kimlikle tek partition'a gider.
 *
 * <p><b>Neden JPA değil?</b> Yazma tek bir {@code insert ... on conflict (hold_id) do nothing}: aynı tutmanın iki
 * isteğinden biri yazar, öbürü 0 satır görür. JPA'da aynı iş kısıt ihlaliyle ({@code DataIntegrityViolationException})
 * öğrenilirdi; ihlal işlemi bozar, akış hatayla yönetilirdi. Durum geçişleri (ödeme isteği, olaylarla gelen sonuç,
 * süre aşımı, iptal; ADR-0047, ADR-0074, ADR-0094) koşullu: {@code update ... where status = :beklenen and version = :önceki}
 * (ADR-0082), yarışı ve tekrar gelen olayı satır sayısıyla öğrenir; JPA'ya geçmek için neden yok.
 */
@Repository
class JdbcBookingRepository implements BookingRepository {

    private static final String COLUMNS = """
            id, customer_id, provider_id, kind, hold_id, event_id, section, resource_id, price_amount, price_currency,
            status, expires_at, created_at, payment_id, contact_email, contact_locale, payment_failure,
            cancellation_reason, version, items""";

    /** Tutmanın rezervasyonu: kimlik koruma tablosundan, rezervasyon kimlikle (tek partition). */
    static final String FIND_BY_HOLD = "select " + COLUMNS
            + " from booking where id = (select booking_id from booking_hold where hold_id = :hold)";

    /** Süresi dolan, ödeme bekleyen rezervasyonlar; kısmi indeksten (V9, BookingQueryPlanIT). */
    static final String FIND_DUE = """
            select id from booking
             where status = 'PENDING_PAYMENT' and expires_at <= :before
             order by expires_at
             limit :limit""";

    /** Etkinliğin onaylı rezervasyonları; kısmi indeksten (V12, BookingQueryPlanIT). */
    static final String FIND_CONFIRMED_BY_EVENT = """
            select id from booking
             where status = 'CONFIRMED' and event_id = :event
             order by id
             limit :limit""";

    /** Kaynağın onaylı rezervasyonları; kısmi indeksten (V12, BookingQueryPlanIT). */
    static final String FIND_CONFIRMED_BY_RESOURCE = """
            select id from booking
             where status = 'CONFIRMED' and resource_id = :resource
             order by id
             limit :limit""";

    /** Müşterinin ilk sayfası. */
    static final String LIST_FIRST =
            "select " + COLUMNS + " from booking where customer_id = :customer order by id limit :limit";

    /** Müşterinin sonraki sayfası: imleçten sonra. */
    static final String LIST_AFTER = "select " + COLUMNS
            + " from booking where customer_id = :customer and id > :after order by id limit :limit";

    /** Müşterinin en yeni rezervasyonları (ADR-0099); aynı indeks sondan okunur. */
    static final String LIST_NEWEST_FIRST =
            "select " + COLUMNS + " from booking where customer_id = :customer order by id desc limit :limit";

    /** Yeniden eskiye sonraki sayfa: imleçten öncekiler. */
    static final String LIST_NEWEST_BEFORE = "select " + COLUMNS
            + " from booking where customer_id = :customer and id < :after order by id desc limit :limit";

    /**
     * Aralıkta açılan rezervasyonların toplamları (ADR-0087). Süzgeç kimlikte: partition anahtarı o, sorgu yalnızca
     * aralığın aylarını okur; açılış anı kimliğin zamanıyla aynı milisaniye (BookingId.newId, Booking.open).
     */
    static final String TOTALS_OPENED_BETWEEN = """
            select status, price_currency, count(*) as bookings, sum(price_amount) as amount
            from booking
            where id >= :from and id < :to
            group by status, price_currency
            order by status, price_currency""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcBookingRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public boolean insert(Booking booking) {
        // Önce koruma satırı: tutma zaten alınmışsa 0 satır döner, rezervasyon da yazılmaz. Tek cümle: ikisi birlikte
        // yazılır ya da hiçbiri; yabancı anahtar gerekmez. SELECT listesindeki tipsiz parametre (null) text sayılır:
        // boş
        // olabilenler açıkça tiplenir.
        return jdbc.sql("""
                        with claimed as (
                            insert into booking_hold (hold_id, booking_id) values (:hold, :id)
                            on conflict (hold_id) do nothing
                            returning booking_id)
                        insert into booking (""" + COLUMNS + """
                        )
                        select booking_id, :customer, :provider, :kind, :hold, cast(:event as uuid),
                               cast(:section as varchar), cast(:resource as uuid), :amount, :currency, :status,
                               :expiresAt, :createdAt, cast(:payment as uuid), cast(:email as varchar),
                               cast(:locale as varchar), cast(:failure as varchar), cast(:cancellation as varchar),
                               :version, cast(:items as jsonb)
                          from claimed""")
                        .param("id", booking.id().value())
                        .param("customer", booking.customerId())
                        .param("provider", booking.providerId())
                        .param("kind", booking.hold().kind().name())
                        .param("hold", booking.hold().holdId())
                        .param("event", eventId(booking.hold()))
                        .param("section", section(booking.hold()))
                        .param("resource", resourceId(booking.hold()))
                        .param("amount", booking.price().amount())
                        .param("currency", booking.price().currency().getCurrencyCode())
                        .param("status", booking.status().name())
                        .param("expiresAt", utc(booking.expiresAt()))
                        .param("createdAt", utc(booking.createdAt()))
                        .param("payment", booking.paymentId())
                        .param("email", booking.contact().email())
                        .param("locale", booking.contact().locale())
                        .param("failure", booking.paymentFailure())
                        .param("cancellation", reason(booking))
                        .param("version", booking.version())
                        .param("items", items(booking))
                        .update()
                == 1;
    }

    @Override
    public boolean update(Booking next, BookingStatus expected) {
        return jdbc.sql("""
                        update booking set status = :status, payment_id = cast(:payment as uuid),
                               payment_failure = cast(:failure as varchar),
                               cancellation_reason = cast(:cancellation as varchar), version = :version
                         where id = :id and status = :expected and version = :previous""")
                        .param("status", next.status().name())
                        .param("payment", next.paymentId())
                        .param("failure", next.paymentFailure())
                        .param("cancellation", reason(next))
                        .param("id", next.id().value())
                        .param("expected", expected.name())
                        .param("version", next.version())
                        .param("previous", next.version() - 1)
                        .update()
                == 1;
    }

    @Override
    public Optional<Booking> findById(BookingId id) {
        return jdbc.sql("select " + COLUMNS + " from booking where id = :id")
                .param("id", id.value())
                .query(this::booking)
                .optional();
    }

    /** Kısmi indeksle (V9, {@code booking_expiry_due_idx}): yalnızca ödeme bekleyenler, bitişe göre sıralı. */
    @Override
    public List<BookingId> findDue(Instant expiredBefore, int limit) {
        return jdbc.sql(FIND_DUE)
                .param("before", utc(expiredBefore))
                .param("limit", limit)
                .query((rs, _) -> new BookingId(rs.getObject("id", UUID.class)))
                .list();
    }

    @Override
    public List<BookingId> findConfirmedByEvent(UUID eventId, int limit) {
        return jdbc.sql(FIND_CONFIRMED_BY_EVENT)
                .param("event", eventId)
                .param("limit", limit)
                .query((rs, _) -> new BookingId(rs.getObject("id", UUID.class)))
                .list();
    }

    @Override
    public List<BookingId> findConfirmedByResource(UUID resourceId, int limit) {
        return jdbc.sql(FIND_CONFIRMED_BY_RESOURCE)
                .param("resource", resourceId)
                .param("limit", limit)
                .query((rs, _) -> new BookingId(rs.getObject("id", UUID.class)))
                .list();
    }

    @Override
    public Optional<Booking> findByHold(UUID holdId) {
        return jdbc.sql(FIND_BY_HOLD).param("hold", holdId).query(this::booking).optional();
    }

    @Override
    public List<StatusTotal> totalsOpenedBetween(Instant from, Instant to) {
        return jdbc.sql(TOTALS_OPENED_BETWEEN)
                .param("from", lowestIdAt(from))
                .param("to", lowestIdAt(to))
                .query((rs, _) -> new StatusTotal(
                        BookingStatus.valueOf(rs.getString("status")),
                        rs.getString("price_currency"),
                        rs.getLong("bookings"),
                        rs.getBigDecimal("amount")))
                .list();
    }

    /**
     * O milisaniyenin en küçük UUIDv7'si: zaman 48 bit, gerisi sıfır. PostgreSQL UUID'yi bayt bayt karşılaştırır; o
     * milisaniyede ve sonrasında üretilen her kimlik bundan büyük ya da eşit, öncekiler küçük.
     */
    static UUID lowestIdAt(Instant moment) {
        return new UUID(moment.toEpochMilli() << 16, 0L);
    }

    @Override
    public List<Booking> listByCustomer(UUID customerId, @Nullable BookingId after, int limit, boolean newestFirst) {
        // İlk sayfa ve sonraki sayfalar iki ayrı sorgu (ADR-0025, ADR-0052). Tek sorgu "after boşsa ya da id > after"
        // derdi. Sürücü birkaç çalıştırmadan sonra hazırlanmış sorguya geçer; PostgreSQL o zaman genel planı
        // seçebilir. Genel planda "id > ?" indeks koşulu değil süzgeçtir: her sayfa müşterinin ilk satırından okunur,
        // önceki sayfalar atılır (BookingQueryPlanIT).
        String sql;
        if (newestFirst) {
            sql = after == null ? LIST_NEWEST_FIRST : LIST_NEWEST_BEFORE;
        } else {
            sql = after == null ? LIST_FIRST : LIST_AFTER;
        }
        return jdbc.sql(sql)
                .param("customer", customerId)
                .param("after", after == null ? null : after.value())
                .param("limit", limit)
                .query(this::booking)
                .list();
    }

    private static @Nullable UUID eventId(HoldRef hold) {
        return switch (hold) {
            case HoldRef.Slot slot -> slot.eventId();
            case HoldRef.Quantity quantity -> quantity.eventId();
            case HoldRef.Range range -> null;
        };
    }

    private static @Nullable String section(HoldRef hold) {
        return hold instanceof HoldRef.Quantity quantity ? quantity.section() : null;
    }

    private static @Nullable UUID resourceId(HoldRef hold) {
        return hold instanceof HoldRef.Range range ? range.resourceId() : null;
    }

    private Booking booking(ResultSet rs, int row) throws SQLException {
        UUID holdId = Objects.requireNonNull(rs.getObject("hold_id", UUID.class));
        return new Booking(
                new BookingId(Objects.requireNonNull(rs.getObject("id", UUID.class))),
                Objects.requireNonNull(rs.getObject("customer_id", UUID.class)),
                Objects.requireNonNull(rs.getObject("provider_id", UUID.class)),
                HoldRef.of(
                        HoldKind.valueOf(Objects.requireNonNull(rs.getString("kind"))),
                        holdId,
                        rs.getObject("event_id", UUID.class),
                        rs.getString("section"),
                        rs.getObject("resource_id", UUID.class)),
                Money.of(
                        Objects.requireNonNull(rs.getBigDecimal("price_amount")),
                        Objects.requireNonNull(rs.getString("price_currency"))),
                BookingStatus.valueOf(Objects.requireNonNull(rs.getString("status"))),
                instant(rs, "expires_at"),
                instant(rs, "created_at"),
                rs.getObject("payment_id", UUID.class),
                new Contact(rs.getString("contact_email"), rs.getString("contact_locale")),
                rs.getString("payment_failure"),
                reason(rs.getString("cancellation_reason")),
                rs.getLong("version"),
                items(rs.getString("items")));
    }

    private @Nullable String items(Booking booking) {
        HeldItems items = booking.items();
        return items == null ? null : json.writeValueAsString(HeldItemsJson.from(items));
    }

    private @Nullable HeldItems items(@Nullable String column) {
        return column == null
                ? null
                : json.readValue(column, HeldItemsJson.class).toDomain();
    }

    private static @Nullable String reason(Booking booking) {
        CancellationReason reason = booking.cancellation();
        return reason == null ? null : reason.name();
    }

    private static @Nullable CancellationReason reason(@Nullable String column) {
        return column == null ? null : CancellationReason.valueOf(column);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class))
                .toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
