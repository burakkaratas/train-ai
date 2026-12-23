package com.reservation.platform.clickhouse;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Executor;
import javax.sql.DataSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Okuma modelinin yazarı (ADR-0079, ADR-0082): {@code reporting_ingest} kullanıcısıyla ayrı bir havuz. Yalnızca
 * olayları yazan servis açar ({@code reservation.clickhouse.ingest.enabled}); yetkisi yalnızca {@code INSERT}.
 *
 * <p>Bean {@code DataSource} değil, onu taşıyan bir sınıf: ikinci bir {@code DataSource} bean'i Spring Boot'un
 * {@code JdbcClient}'ını ve sağlık göstergesini hangisine bağlanacağı sorusuyla bırakırdı; servisin {@code DataSource}'u
 * okuyucu kalır. Havuz ilk bağlantıda açılır, uygulama kapanırken kapanır.
 *
 * <p>Yanıt gelmeyen yazma {@code writeTimeout} sonra düşer: ödünç verilen her bağlantıya
 * {@link Connection#setNetworkTimeout}. Sürücünün {@code socket_timeout} özelliği yalnızca bağlantının kurulmasını
 * sınırlar: JDBC v2 {@code getNetworkTimeout()}'ta 0 döner, HikariCP bağlantıyı kurduktan sonra o 0'ı (sınırsız) geri
 * yazar. Havuz bağlantı geri gelince süreyi kendi değerine döndürür.
 */
public final class ClickHouseIngest implements DisposableBean {

    /** Sürücü süre dolunca yalnızca soketi kapatır; ayrı bir thread gerekmez. */
    private static final Executor IN_PLACE = Runnable::run;

    private final HikariDataSource pool;
    private final DataSource dataSource;

    ClickHouseIngest(HikariDataSource pool, Duration writeTimeout) {
        this.pool = pool;
        int millis = Math.toIntExact(writeTimeout.toMillis());
        this.dataSource = new DelegatingDataSource(pool) {
            @Override
            public Connection getConnection() throws SQLException {
                Connection connection = super.getConnection();
                connection.setNetworkTimeout(IN_PLACE, millis);
                return connection;
            }
        };
    }

    /** Yazarın havuzu; yalnızca okuma modelinin adaptörü kullanır (ArchUnit {@code CLICKHOUSE_STAYS_IN_ITS_ADAPTER}). */
    public DataSource dataSource() {
        return dataSource;
    }

    @Override
    public void destroy() {
        pool.close();
    }
}
