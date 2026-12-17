package com.reservation.platform.error.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * {@code error_message} tablosu, düz SQL ile ({@link JdbcClient}). Tabloyu platform açar, servisin şemasında
 * (ADR-0026); servisin JPA'sına ve entity'lerine karışmaz.
 */
public final class JdbcErrorMessageStore implements ErrorMessageStore {

    private static final String COLUMNS = "code, locale, message, updated_at, updated_by";

    private final JdbcClient jdbc;

    public JdbcErrorMessageStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<String> find(String code, String locale) {
        return jdbc.sql("select message from error_message where code = ? and locale = ?")
                .params(code, locale)
                .query(String.class)
                .optional();
    }

    @Override
    public List<ErrorMessageOverride> findAll() {
        return jdbc.sql("select " + COLUMNS + " from error_message order by code, locale")
                .query(JdbcErrorMessageStore::row)
                .list();
    }

    /** Tek SQL: önce okuyup sonra yazmak, aynı anda gelen iki istekte çakışırdı ({@code on conflict}). */
    @Override
    public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
        return jdbc.sql("""
                        insert into error_message (code, locale, message, updated_by) values (?, ?, ?, ?)
                        on conflict (code, locale)
                        do update set message = excluded.message, updated_at = now(), updated_by = excluded.updated_by
                        returning %s""".formatted(COLUMNS))
                .params(code, locale, message, updatedBy)
                .query(JdbcErrorMessageStore::row)
                .single();
    }

    /**
     * Satır, elle: {@code timestamptz} JDBC'de {@link OffsetDateTime}'dır (PostgreSQL sürücüsü {@code Instant}
     * vermez), {@code uuid} ise {@link UUID}.
     */
    private static ErrorMessageOverride row(ResultSet row, int index) throws SQLException {
        return new ErrorMessageOverride(
                row.getString("code"),
                row.getString("locale"),
                row.getString("message"),
                row.getObject("updated_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_by", UUID.class));
    }

    @Override
    public void delete(String code, String locale) {
        jdbc.sql("delete from error_message where code = ? and locale = ?")
                .params(code, locale)
                .update();
    }
}
