package com.reservation.platform.clickhouse;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Okuma modelinin ClickHouse'u ({@code reservation.clickhouse.*}, ADR-0079, ADR-0080).
 *
 * <pre>{@code
 * reservation:
 *   clickhouse:
 *     url: jdbc:clickhouse:http://clickhouse:8123   # veritabanısız: veritabanını sahibi açar
 *     database: reporting
 *     owner:
 *       password: ${REPORTING_OWNER_CLICKHOUSE_PASSWORD}
 *     reader:
 *       password: ${REPORTING_RO_CLICKHOUSE_PASSWORD}
 *     ingest:
 *       enabled: true                                # olayları yazan servis (reporting-service)
 *       password: ${REPORTING_INGEST_CLICKHOUSE_PASSWORD}
 * }</pre>
 *
 * <p>Servis yalnızca {@code database}'i yazar; adres ve yerel parolalar {@link ClickHouseDefaultsEnvironmentPostProcessor}'dan.
 *
 * @param url JDBC v2 adresi, veritabanısız ve parametresiz; yoksa ClickHouse kullanılmaz
 * @param database okuma modelinin veritabanı
 * @param owner şemanın sahibi: göçler bu kimlikle koşar
 * @param reader raporların okuyucusu: servisin {@code DataSource}'u
 * @param ingest olayların yazarı: {@link ClickHouseIngest}
 * @param migrations göçler
 */
@ConfigurationProperties("reservation.clickhouse")
public record ClickHouseProperties(
        @Nullable String url,
        @DefaultValue("reporting") String database,
        @DefaultValue Owner owner,
        @DefaultValue Reader reader,
        @DefaultValue Ingest ingest,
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
     * Raporların okuyucusu (ADR-0079, ADR-0081, ADR-0085): salt okur profil ve kota sunucuda.
     *
     * @param user kullanıcının adı
     * @param password parolası; yerelde kullanıcının adı (compose)
     * @param poolSize bağlantı havuzunun boyu
     * @param queryTimeout yanıt gelmeyen sorgu bu kadar sonra düşer (bağlantının ağ süresi; sürücünün varsayılanı
     *     sınırsız). Sunucunun kendi sınırından ({@code max_execution_time}, 10 s) uzun: yavaş sorguyu sunucu keser, bu
     *     süre donmuş ya da ulaşılamayan sunucu için. Havuzdan bağlantı almak ve doğrulamak da en çok bu kadar
     * @param circuitBreaker okuyucunun devresi ({@link ClickHouseReads}): ulaşılamama ve süre düşüş sayılır
     */
    public record Reader(
            @DefaultValue("reporting_ro") String user,
            @Nullable String password,
            @DefaultValue("4") int poolSize,
            @DefaultValue("15s") Duration queryTimeout,
            @DefaultValue CircuitBreakerSettings circuitBreaker) {}

    /**
     * Olayların yazarı (ADR-0079, ADR-0082): yalnızca {@code INSERT}; okuyamaz, DDL yapamaz.
     *
     * @param enabled servis olay yazıyor mu; yalnızca okuma modelinin tüketicisinde açık
     * @param user kullanıcının adı
     * @param password parolası; yerelde kullanıcının adı (compose)
     * @param poolSize bağlantı havuzunun boyu: dinleyici thread'i başına bir toplu yazma
     * @param writeTimeout yanıt gelmeyen yazma bu kadar sonra düşer (bağlantının ağ süresi; sürücünün varsayılanı
     *     sınırsız); havuzdan bağlantı almak ve doğrulamak da en çok bu kadar: donmuş bir sunucu dinleyici thread'ini tüketicinin {@code max.poll.interval.ms}'inden (5 dk) uzun
     *     tutmasın, hata işleyicisi yeniden denesin
     */
    public record Ingest(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("reporting_ingest") String user,
            @Nullable String password,
            @DefaultValue("3") int poolSize,
            @DefaultValue("30s") Duration writeTimeout) {}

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
