package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.platform.clickhouse.ClickHouseIngest;
import com.reservation.reporting.application.port.out.ReadModelWriter;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipFee;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.SaleChange;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Okuma modelinin yazarı (ADR-0082): platformun {@code reporting_ingest} havuzuyla ({@link ClickHouseIngest}), tablo
 * başına bir toplu INSERT. Sürücü (JDBC v2) partiyi tek bir istekte gönderir: ClickHouse'ta her INSERT diskte bir
 * parça, satır başına INSERT parçaları ve arka plandaki birleştirmeyi boğardı (Kendin dene 2).
 *
 * <p>Yalnızca ekler. Tekrar ve son durum motorun işi: {@code booking_current} {@code ReplacingMergeTree(version)},
 * olay tabloları durum değişikliğinin anahtarıyla {@code ReplacingMergeTree}. Zamanlar milisaniye olarak
 * ({@code fromUnixTimestamp64Milli}): sürücünün saat dilimi yorumuna kalmaz.
 */
@Repository
class ClickHouseReadModelWriter implements ReadModelWriter {

    private static final String BOOKING_CURRENT = """
            INSERT INTO booking_current (provider_id, booking_id, status, allocation, event_id, section, resource_id,
                                         amount, currency, created_at, expires_at, updated_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, fromUnixTimestamp64Milli(?, 'UTC'), fromUnixTimestamp64Milli(?, 'UTC'),
                    fromUnixTimestamp64Milli(?, 'UTC'), ?)""";

    private static final String BOOKING_STATUS_CHANGE = """
            INSERT INTO fact_booking_status_change (provider_id, occurred_at, booking_id, version, status, allocation,
                                                    message_id)
            VALUES (?, fromUnixTimestamp64Milli(?, 'UTC'), ?, ?, ?, ?, ?)""";

    private static final String PAYMENT = """
            INSERT INTO fact_payment (provider_id, occurred_at, payment_id, version, booking_id, outcome, amount,
                                      signed_amount, currency, decline_reason, message_id)
            VALUES (?, fromUnixTimestamp64Milli(?, 'UTC'), ?, ?, ?, ?, ?, ?, ?, ?, ?)""";

    private static final String RESOURCE_SECTION = """
            INSERT INTO dim_resource_section (provider_id, resource_id, section, capacity, numbered, defined_at,
                                              message_id)
            VALUES (?, ?, ?, ?, ?, fromUnixTimestamp64Milli(?, 'UTC'), ?)""";

    private static final String EVENT = """
            INSERT INTO dim_event (provider_id, event_id, resource_id, name, starts_at, ends_at, status, version,
                                   changed_at, message_id)
            VALUES (?, ?, ?, ?, fromUnixTimestamp64Milli(?, 'UTC'), fromUnixTimestamp64Milli(?, 'UTC'), ?, ?,
                    fromUnixTimestamp64Milli(?, 'UTC'), ?)""";

    private static final String SALE = """
            INSERT INTO fact_sale (provider_id, booking_id, section, sold_at, allocation, event_id, resource_id, units,
                                   range_start, range_end, message_id)
            VALUES (?, ?, ?, fromUnixTimestamp64Milli(?, 'UTC'), ?, ?, ?, ?, fromUnixTimestamp64Milli(?, 'UTC'),
                    fromUnixTimestamp64Milli(?, 'UTC'), ?)""";

    private static final String MEMBERSHIP = """
            INSERT INTO membership_current (provider_id, membership_id, plan_id, status, started_at, ended_at,
                                            cancel_requested, version, message_id)
            VALUES (?, ?, ?, ?, fromUnixTimestamp64Milli(?, 'UTC'), fromUnixTimestamp64Milli(?, 'UTC'), ?, ?, ?)""";

    private static final String MEMBERSHIP_FEE = """
            INSERT INTO fact_membership_payment (provider_id, occurred_at, payment_id, membership_id, period, amount,
                                                 currency, message_id)
            VALUES (?, fromUnixTimestamp64Milli(?, 'UTC'), ?, ?, ?, ?, ?, ?)""";

    private static final String WATERMARK =
            "INSERT INTO ingest_watermark (source, occurred_at) VALUES (?, fromUnixTimestamp64Milli(?, 'UTC'))";

    private final JdbcTemplate jdbc;

    ClickHouseReadModelWriter(ClickHouseIngest ingest) {
        this.jdbc = new JdbcTemplate(ingest.dataSource());
    }

    /** Önce huni, sonra son durum: arada düşülürse parti yeniden gelir, ikisi de yeniden yazılır (tekrar zararsız). */
    @Override
    public void bookings(List<BookingChange> changes) {
        batch(BOOKING_STATUS_CHANGE, changes, ClickHouseReadModelWriter::statusChange);
        batch(BOOKING_CURRENT, changes, ClickHouseReadModelWriter::current);
    }

    @Override
    public void payments(List<PaymentChange> changes) {
        batch(PAYMENT, changes, ClickHouseReadModelWriter::payment);
    }

    /** Bölümler ve etkinlikler ayrı tablolarda: partide hangisi varsa o yazılır. */
    @Override
    public void catalog(List<CatalogChange> changes) {
        List<SectionRow> sections = new ArrayList<>();
        List<CatalogChange.EventChanged> events = new ArrayList<>();
        for (CatalogChange change : changes) {
            switch (change) {
                case CatalogChange.ResourceDefined resource ->
                    resource.sections().forEach(section -> sections.add(new SectionRow(resource, section)));
                case CatalogChange.EventChanged event -> events.add(event);
            }
        }
        if (!sections.isEmpty()) {
            batch(RESOURCE_SECTION, sections, ClickHouseReadModelWriter::section);
        }
        if (!events.isEmpty()) {
            batch(EVENT, events, ClickHouseReadModelWriter::event);
        }
    }

    /** Slot ve adette bölüm başına bir satır; aralıkta bölümsüz bir satır. */
    @Override
    public void sales(List<SaleChange> changes) {
        List<SaleRow> rows = new ArrayList<>();
        for (SaleChange sale : changes) {
            if (sale.sections().isEmpty()) {
                rows.add(new SaleRow(sale, "", 0));
            } else {
                sale.sections().forEach(sold -> rows.add(new SaleRow(sale, sold.section(), sold.units())));
            }
        }
        batch(SALE, rows, ClickHouseReadModelWriter::sale);
    }

    @Override
    public void memberships(List<MembershipChange> changes) {
        batch(MEMBERSHIP, changes, ClickHouseReadModelWriter::membership);
    }

    @Override
    public void membershipFees(List<MembershipFee> fees) {
        batch(MEMBERSHIP_FEE, fees, ClickHouseReadModelWriter::fee);
    }

    @Override
    public void advance(ChangeSource source, Instant latest) {
        jdbc.update(WATERMARK, source.name(), latest.toEpochMilli());
    }

    /** Partinin satırları tek {@code executeBatch}: sürücü onları tek INSERT isteğinde gönderir. */
    private <T> void batch(String sql, List<T> rows, RowSetter<T> row) {
        jdbc.batchUpdate(sql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement statement, int index) throws SQLException {
                row.setValues(statement, rows.get(index));
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
    }

    /** Bir satırın parametreleri; Spring'in karşılığı 7.1'de kullanımdan kalktı. */
    @FunctionalInterface
    private interface RowSetter<T> {
        void setValues(PreparedStatement statement, T row) throws SQLException;
    }

    private record SectionRow(CatalogChange.ResourceDefined resource, CatalogChange.SectionCapacity section) {}

    private record SaleRow(SaleChange sale, String section, int units) {}

    private static void section(PreparedStatement statement, SectionRow row) throws SQLException {
        statement.setObject(1, row.resource().providerId());
        statement.setObject(2, row.resource().resourceId());
        statement.setString(3, row.section().section());
        statement.setLong(4, row.section().capacity());
        statement.setBoolean(5, row.section().numbered());
        statement.setLong(6, row.resource().occurredAt().toEpochMilli());
        statement.setObject(7, row.resource().messageId());
    }

    private static void event(PreparedStatement statement, CatalogChange.EventChanged event) throws SQLException {
        statement.setObject(1, event.providerId());
        statement.setObject(2, event.eventId());
        statement.setObject(3, event.resourceId());
        statement.setString(4, event.name());
        statement.setLong(5, event.startsAt().toEpochMilli());
        statement.setLong(6, event.endsAt().toEpochMilli());
        statement.setString(7, event.status().name());
        statement.setLong(8, event.version());
        statement.setLong(9, event.occurredAt().toEpochMilli());
        statement.setObject(10, event.messageId());
    }

    private static void sale(PreparedStatement statement, SaleRow row) throws SQLException {
        SaleChange sale = row.sale();
        statement.setObject(1, sale.providerId());
        statement.setObject(2, sale.bookingId());
        statement.setString(3, row.section());
        statement.setLong(4, sale.soldAt().toEpochMilli());
        statement.setString(5, sale.allocation().name());
        statement.setObject(6, sale.eventId());
        statement.setObject(7, sale.resourceId());
        statement.setLong(8, row.units());
        statement.setObject(9, millis(sale.rangeStart()));
        statement.setObject(10, millis(sale.rangeEnd()));
        statement.setObject(11, sale.messageId());
    }

    private static void membership(PreparedStatement statement, MembershipChange change) throws SQLException {
        statement.setObject(1, change.providerId());
        statement.setObject(2, change.membershipId());
        statement.setObject(3, change.planId());
        statement.setString(4, change.state().name());
        statement.setLong(5, change.startedAt().toEpochMilli());
        statement.setObject(6, millis(change.endedAt()));
        statement.setBoolean(7, change.cancelRequested());
        statement.setLong(8, change.version());
        statement.setObject(9, change.messageId());
    }

    private static void fee(PreparedStatement statement, MembershipFee fee) throws SQLException {
        statement.setObject(1, fee.providerId());
        statement.setLong(2, fee.occurredAt().toEpochMilli());
        statement.setObject(3, fee.paymentId());
        statement.setObject(4, fee.membershipId());
        statement.setLong(5, fee.period());
        statement.setBigDecimal(6, fee.amount());
        statement.setString(7, fee.currency());
        statement.setObject(8, fee.messageId());
    }

    private static @Nullable Long millis(@Nullable Instant moment) {
        return moment == null ? null : moment.toEpochMilli();
    }

    private static void current(PreparedStatement statement, BookingChange change) throws SQLException {
        BookingRow row = change.state();
        statement.setObject(1, row.providerId());
        statement.setObject(2, row.bookingId());
        statement.setString(3, row.status().name());
        statement.setString(4, row.allocation().name());
        statement.setObject(5, row.eventId());
        statement.setString(6, row.section());
        statement.setObject(7, row.resourceId());
        statement.setBigDecimal(8, row.amount());
        statement.setString(9, row.currency());
        statement.setLong(10, row.createdAt().toEpochMilli());
        statement.setLong(11, row.expiresAt().toEpochMilli());
        statement.setLong(12, row.updatedAt().toEpochMilli());
        statement.setLong(13, change.version());
    }

    private static void statusChange(PreparedStatement statement, BookingChange change) throws SQLException {
        BookingRow row = change.state();
        statement.setObject(1, row.providerId());
        statement.setLong(2, change.occurredAt().toEpochMilli());
        statement.setObject(3, row.bookingId());
        statement.setLong(4, change.version());
        statement.setString(5, row.status().name());
        statement.setString(6, row.allocation().name());
        statement.setObject(7, change.messageId());
    }

    private static void payment(PreparedStatement statement, PaymentChange change) throws SQLException {
        statement.setObject(1, change.providerId());
        statement.setLong(2, change.occurredAt().toEpochMilli());
        statement.setObject(3, change.paymentId());
        statement.setLong(4, change.version());
        statement.setObject(5, change.bookingId());
        statement.setString(6, change.outcome().name());
        statement.setBigDecimal(7, change.amount());
        statement.setBigDecimal(8, change.signedAmount());
        statement.setString(9, change.currency());
        statement.setString(10, change.declineReason());
        statement.setObject(11, change.messageId());
    }
}
