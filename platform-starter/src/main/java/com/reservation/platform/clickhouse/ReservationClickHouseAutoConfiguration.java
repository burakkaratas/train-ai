package com.reservation.platform.clickhouse;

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
 * </ul>
 */
@AutoConfiguration(beforeName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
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
        HikariDataSource source = new HikariDataSource();
        source.setPoolName("clickhouse-reader");
        source.setJdbcUrl(ClickHouseMigrator.databaseUrl(properties));
        source.setUsername(reader.user());
        source.setPassword(Objects.requireNonNullElse(reader.password(), ""));
        source.setMaximumPoolSize(reader.poolSize());
        return source;
    }
}
