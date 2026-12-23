package com.reservation.platform.clickhouse;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Okuma modelinin bağlantı varsayılanları (ADR-0079, ADR-0081). Servis yalnızca veritabanını verir:
 *
 * <pre>{@code
 * reservation:
 *   clickhouse:
 *     database: reporting
 * }</pre>
 *
 * <p>Gerisi buradan gelir: adres {@code jdbc:clickhouse:http://localhost:8123} (docker compose), kullanıcılar
 * {@link ClickHouseProperties}'in varsayılanları ({@code reporting_owner}, {@code reporting_ro}, {@code reporting_ingest}).
 *
 * <p><b>Parolalar yalnızca {@code dev} profilinde</b> varsayılanlı (kullanıcının adı, compose'daki gibi; ADR-0045). Öbür
 * ortamlarda {@code RESERVATION_CLICKHOUSE_OWNER_PASSWORD}, {@code RESERVATION_CLICKHOUSE_READER_PASSWORD} ve
 * (yazan serviste) {@code RESERVATION_CLICKHOUSE_INGEST_PASSWORD} verilmezse bağlantı açılmaz.
 *
 * <p>Veritabanı yoksa (öbür servisler) hiçbir şey eklenmez. Kaynak <b>en düşük önceliğe</b> eklenir: servisin
 * {@code application.yaml}'ı ve ortam değişkenleri her zaman üstün gelir.
 */
public final class ClickHouseDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationClickHouseDefaults";
    static final String DATABASE = "reservation.clickhouse.database";
    static final String DEFAULT_URL = "jdbc:clickhouse:http://localhost:8123";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.getProperty(DATABASE) == null) {
            return;
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("reservation.clickhouse.url", DEFAULT_URL);
        if (ReservationProfiles.isDev(environment)) {
            defaults.put(
                    "reservation.clickhouse.owner.password", "${reservation.clickhouse.owner.user:reporting_owner}");
            defaults.put(
                    "reservation.clickhouse.reader.password", "${reservation.clickhouse.reader.user:reporting_ro}");
            defaults.put(
                    "reservation.clickhouse.ingest.password", "${reservation.clickhouse.ingest.user:reporting_ingest}");
        }
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
