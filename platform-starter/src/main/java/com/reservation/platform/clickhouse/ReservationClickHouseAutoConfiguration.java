package com.reservation.platform.clickhouse;

import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.support.ResourcePatternResolver;

/**
 * Okuma modeli (ADR-0079, ADR-0080, ADR-0081): ClickHouse adresi verilmişse ({@code reservation.clickhouse.url}) ve
 * JDBC v2 sürücüsü classpath'teyse:
 *
 * <ul>
 *   <li>göçler açılışta uygulanır ({@link ClickHouseMigrator}, şemanın sahibiyle);
 *   <li>servisin {@code DataSource}'u raporların okuyucusudur ({@code reporting_ro}, HikariCP). Göçlerden sonra açılır:
 *       şema hazır olmadan sorgu yok. Spring Boot'un kendi {@code DataSource}'u geri çekilir, {@code JdbcClient} bunun
 *       üstüne kurulur.
 *   <li>okuyucunun sorguları {@link ClickHouseReads}'ten, {@value ClickHouseReads#NAME} devresiyle (ADR-0085); bağlantı
 *       ve sorgu {@code reservation.clickhouse.reader.query-timeout} ile sınırlı;
 *   <li>olayları yazan serviste ({@code reservation.clickhouse.ingest.enabled}) yazarın havuzu
 *       ({@link ClickHouseIngest}, {@code reporting_ingest}); o da göçlerden sonra.
 * </ul>
 */
@AutoConfiguration(
        beforeName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        after = ReservationResilienceAutoConfiguration.class)
@ConditionalOnClass(name = "com.clickhouse.jdbc.Driver")
@ConditionalOnProperty("reservation.clickhouse.url")
@EnableConfigurationProperties(ClickHouseProperties.class)
public class ReservationClickHouseAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBooleanProperty(name = "reservation.clickhouse.migrations.enabled", matchIfMissing = true)
    ClickHouseMigrator reservationClickHouseMigrator(
            ClickHouseProperties properties, ResourcePatternResolver resources) {
        return new ClickHouseMigrator(
                properties,
                ClickHouseMigrations.load(resources, properties.migrations().location()));
    }

    /**
     * Havuz ilk bağlantıda açılır. Salt okurluk sunucuda: kullanıcının yetkisi yalnızca {@code SELECT}, profili
     * {@code readonly=1} (ADR-0079); havuzun {@code readOnly}'si buna bir şey eklemez.
     */
    @Bean
    @ConditionalOnClass(name = "com.zaxxer.hikari.HikariDataSource")
    @ConditionalOnMissingBean(DataSource.class)
    DataSource reservationClickHouseReader(
            ClickHouseProperties properties, ObjectProvider<ClickHouseMigrator> migrations) {
        migrations.ifAvailable(migrator -> {});
        ClickHouseProperties.Reader reader = properties.reader();
        HikariDataSource source = new ClickHouseReaderPool(reader.queryTimeout());
        source.setPoolName("clickhouse-reader");
        source.setJdbcUrl(ClickHouseMigrator.databaseUrl(properties));
        source.setUsername(reader.user());
        source.setPassword(Objects.requireNonNullElse(reader.password(), ""));
        source.setMaximumPoolSize(reader.poolSize());
        // Donmuş sunucuda istek sınırsız beklemesin (ADR-0085): bağlantının kurulması, alınması ve doğrulanması da
        // sorgu süresiyle sınırlı; sorgunun kendisini ClickHouseReaderPool sınırlar.
        long millis = reader.queryTimeout().toMillis();
        source.addDataSourceProperty("socket_timeout", Long.toString(millis));
        source.setConnectionTimeout(millis);
        source.setValidationTimeout(millis);
        return source;
    }

    /** Okuyucunun devresi (ADR-0085): okuma modelinin adaptörü her sorguyu bundan geçirir. */
    @Bean
    @ConditionalOnMissingBean
    ClickHouseReads reservationClickHouseReads(ClickHouseProperties properties, ReservationCircuitBreakers breakers) {
        return new ClickHouseReads(breakers, properties.reader().circuitBreaker());
    }

    /** Havuz ilk bağlantıda açılır; yetki sunucuda: yalnızca {@code INSERT} (ADR-0079). */
    @Bean
    @ConditionalOnClass(name = "com.zaxxer.hikari.HikariDataSource")
    @ConditionalOnMissingBean
    @ConditionalOnBooleanProperty("reservation.clickhouse.ingest.enabled")
    ClickHouseIngest reservationClickHouseIngest(
            ClickHouseProperties properties, ObjectProvider<ClickHouseMigrator> migrations) {
        migrations.ifAvailable(migrator -> {});
        ClickHouseProperties.Ingest ingest = properties.ingest();
        HikariDataSource source = new HikariDataSource();
        source.setPoolName("clickhouse-ingest");
        source.setJdbcUrl(ClickHouseMigrator.databaseUrl(properties));
        source.setUsername(ingest.user());
        source.setPassword(Objects.requireNonNullElse(ingest.password(), ""));
        source.setMaximumPoolSize(ingest.poolSize());
        // Donmuş sunucuda hiçbir adım sınırsız beklemesin. Sürücünün socket_timeout'u bağlantının kurulmasını (sürücü
        // sunucuya ilk sorguyu atar; havuz tembel açılır, ilk bağlantı ilk olayla) sınırlar; havuz sonra bağlantının
        // ağ süresini 0'a döndürür, yazmayı ClickHouseIngest sınırlar. Bağlantı almak ve doğrulamak da writeTimeout.
        long millis = ingest.writeTimeout().toMillis();
        source.addDataSourceProperty("socket_timeout", Long.toString(millis));
        source.setConnectionTimeout(millis);
        source.setValidationTimeout(millis);
        return new ClickHouseIngest(source, ingest.writeTimeout());
    }
}
