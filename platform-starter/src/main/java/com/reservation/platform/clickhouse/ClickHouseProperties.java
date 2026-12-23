package com.reservation.platform.clickhouse;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Okuma modelinin ClickHouse'u ({@code reservation.clickhouse.*}, ADR-0079, ADR-0080).
 *
 * <pre>{@code
 * reservation:
 *   clickhouse:
 *     url: jdbc:clickhouse:http://localhost:8123   # veritabanısız: veritabanını sahibi açar
 *     database: reporting
 *     owner:
 *       password: ${REPORTING_OWNER_CLICKHOUSE_PASSWORD}
 * }</pre>
 *
 * @param url JDBC v2 adresi, veritabanısız ve parametresiz; yoksa ClickHouse kullanılmaz
 * @param database okuma modelinin veritabanı
 * @param owner şemanın sahibi: göçler bu kimlikle koşar
 * @param migrations göçler
 */
@ConfigurationProperties("reservation.clickhouse")
public record ClickHouseProperties(
        @Nullable String url,
        @DefaultValue("reporting") String database,
        @DefaultValue Owner owner,
        @DefaultValue Migrations migrations) {

    /**
     * Şemanın sahibi (ADR-0079): {@code reporting} veritabanında DDL.
     *
     * @param user kullanıcının adı
     * @param password parolası; yerelde kullanıcının adı (compose)
     */
    public record Owner(
            @DefaultValue("reporting_owner") String user,
            @Nullable String password) {}

    /**
     * Göçler (ADR-0080).
     *
     * @param enabled açılışta uygulanır mı
     * @param location göç dosyalarının klasörü; bütün classpath'te aranır
     */
    public record Migrations(
            @DefaultValue("true") boolean enabled,

            @DefaultValue("classpath*:db/clickhouse/migration")
            String location) {}
}
