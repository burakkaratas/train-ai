package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.platform.clickhouse.ClickHouseIngest;
import com.reservation.reporting.application.port.out.ReadModelWriter;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.PaymentChange;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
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
