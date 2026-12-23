package com.reservation.platform.clickhouse;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Executor;

/**
 * Raporların okuyucusunun havuzu (ADR-0085): ödünç verilen her bağlantıya {@link Connection#setNetworkTimeout}, yanıt
 * gelmeyen sorgu {@code queryTimeout} sonra düşer. Yazarınki gibi (ADR-0082, {@link ClickHouseIngest}): sürücünün
 * {@code socket_timeout}'u yalnızca bağlantının kurulmasını sınırlar, HikariCP sonra süreyi 0'a (sınırsız) döndürür.
 * Havuz bağlantı geri gelince süreyi kendi değerine döndürür.
 */
final class ClickHouseReaderPool extends HikariDataSource {

    /** Sürücü süre dolunca yalnızca soketi kapatır; ayrı bir thread gerekmez. */
    private static final Executor IN_PLACE = Runnable::run;

    private final int queryTimeoutMillis;

    ClickHouseReaderPool(Duration queryTimeout) {
        this.queryTimeoutMillis = Math.toIntExact(queryTimeout.toMillis());
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection connection = super.getConnection();
        connection.setNetworkTimeout(IN_PLACE, queryTimeoutMillis);
        return connection;
    }
}
