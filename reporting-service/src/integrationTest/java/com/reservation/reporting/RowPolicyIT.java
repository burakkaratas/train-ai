package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.test.ReservationClickHouse;
import com.reservation.platform.test.ReservationKeycloak;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Satır politikası, uygulamasız (ADR-0084): sorgularda sağlayıcı süzgeci yok, yalnızca kapsam ayarı. Salt okur kullanıcı
 * politikalı her tabloda (olay tabloları, boyutlar, MV hedefleri) yalnızca ayarın sağlayıcısını görür; ayarsız sorgu
 * düşer; şemanın sahibi ve Grafana hepsini görür. Uygulama süzgecini kapatan deney "Kır ve gör"de. Spring bağlamı yalnızca
 * göçler için; dinleyiciler kapalı.
 */
@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RowPolicyIT {

    static final List<String> TABLES = List.of(
            "booking_current",
            "fact_booking_status_change",
            "fact_payment",
            "dim_resource_section",
            "dim_event",
            "fact_sale",
            "revenue_daily",
            "occupancy_event",
            "funnel_daily",
            "membership_current",
            "fact_membership_payment");

    static final Instant AT = Instant.parse("2026-12-24T10:00:00Z");

    final UUID orhan = UUID.randomUUID();
    final UUID zeynep = UUID.randomUUID();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    /** İki sağlayıcı, her tabloda satırıyla; MV hedefleri kaynaklarından (artımlı MV INSERT'te, refreshable yenilemeyle). */
    @BeforeAll
    void twoProvidersInEveryTable() throws SQLException {
        for (UUID provider : List.of(orhan, zeynep)) {
            UUID booking = UUID.randomUUID();
            UUID resource = UUID.randomUUID();
            UUID event = UUID.randomUUID();
            owner("INSERT INTO booking_current VALUES (" + uuid(provider) + ", " + uuid(booking)
                    + ", 'CONFIRMED', 'QUANTITY', " + uuid(event) + ", 'FLOOR', NULL, 480.00, 'TRY', " + millis(AT)
                    + ", " + millis(AT) + ", " + millis(AT) + ", 3)");
            owner("INSERT INTO fact_booking_status_change VALUES (" + uuid(provider) + ", " + millis(AT) + ", "
                    + uuid(booking) + ", 1, 'PENDING_PAYMENT', 'QUANTITY', " + uuid(UUID.randomUUID()) + ")");
            owner("INSERT INTO fact_payment VALUES (" + uuid(provider) + ", " + millis(AT) + ", "
                    + uuid(UUID.randomUUID()) + ", 1, " + uuid(booking) + ", 'CAPTURED', 480.00, 480.00, 'TRY', NULL, "
                    + uuid(UUID.randomUUID()) + ")");
            owner("INSERT INTO dim_resource_section VALUES (" + uuid(provider) + ", " + uuid(resource)
                    + ", 'FLOOR', 500, false, " + millis(AT) + ", " + uuid(UUID.randomUUID()) + ")");
            owner("INSERT INTO dim_event VALUES (" + uuid(provider) + ", " + uuid(event) + ", " + uuid(resource)
                    + ", 'Konser', " + millis(AT) + ", " + millis(AT) + ", 'PUBLISHED', 1, " + millis(AT) + ", "
                    + uuid(UUID.randomUUID()) + ")");
            owner("INSERT INTO fact_sale VALUES (" + uuid(provider) + ", " + uuid(booking) + ", 'FLOOR', "
                    + millis(AT) + ", 'QUANTITY', " + uuid(event) + ", NULL, 2, NULL, NULL, " + uuid(UUID.randomUUID())
                    + ")");
            owner("INSERT INTO membership_current VALUES (" + uuid(provider) + ", " + uuid(UUID.randomUUID()) + ", "
                    + uuid(UUID.randomUUID()) + ", 'ACTIVE', " + millis(AT) + ", NULL, false, 1, "
                    + uuid(UUID.randomUUID()) + ")");
            owner("INSERT INTO fact_membership_payment VALUES (" + uuid(provider) + ", " + millis(AT) + ", "
                    + uuid(UUID.randomUUID()) + ", " + uuid(UUID.randomUUID()) + ", 1, 149.90, 'TRY', "
                    + uuid(UUID.randomUUID()) + ")");
        }
        for (String view : List.of("revenue_daily_refresh", "occupancy_event_refresh")) {
            admin("SYSTEM REFRESH VIEW " + ReservationClickHouse.DATABASE + "." + view);
            admin("SYSTEM WAIT VIEW " + ReservationClickHouse.DATABASE + "." + view);
        }
    }

    @ParameterizedTest
    @FieldSource("TABLES")
    void theReaderSeesOnlyTheProviderOfItsScope(String table) throws SQLException {
        assertThat(providers(ReservationClickHouse.READER, table, "'" + orhan + "'"))
                .containsExactly(orhan.toString());
        assertThat(providers(ReservationClickHouse.READER, table, "'" + zeynep + "'"))
                .containsExactly(zeynep.toString());
    }

    /** Yöneticinin kapsamı: bütün sağlayıcılar. */
    @ParameterizedTest
    @FieldSource("TABLES")
    void theAdminScopeSeesEveryone(String table) throws SQLException {
        assertThat(providers(ReservationClickHouse.READER, table, "'all'"))
                .contains(orhan.toString(), zeynep.toString());
    }

    /** Ayarı unutan sorgu satır döndürmez, düşer: politika kapalı kalır. Bozuk değer hiçbir satıra uymaz. */
    @ParameterizedTest
    @FieldSource("TABLES")
    void aQueryWithoutAScopeFailsAndAWrongScopeSeesNothing(String table) throws SQLException {
        assertThatThrownBy(() -> rows(ReservationClickHouse.READER, "SELECT count() FROM " + table))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("SQL_provider");
        assertThat(providers(ReservationClickHouse.READER, table, "'not-a-provider'"))
                .isEmpty();
    }

    /** Politika yalnızca salt okur kullanıcıya: sahip (MV'ler onun yetkisiyle okur) ve Grafana hepsini görür. */
    @ParameterizedTest
    @FieldSource("TABLES")
    void theOwnerAndGrafanaSeeEveryone(String table) throws SQLException {
        String sql = "SELECT DISTINCT toString(provider_id) FROM " + table;
        assertThat(rows(ReservationClickHouse.OWNER, sql)).contains(orhan.toString(), zeynep.toString());
        assertThat(rows(ReservationClickHouse.GRAFANA, sql)).contains(orhan.toString(), zeynep.toString());
    }

    /**
     * Sağlayıcı taşıyan her tablo (görünümler hariç) bu testin listesinde ve iki politikası var: yeni bir tablo
     * politikasız kalırsa herkese açık olurdu ({@code users_without_row_policies_can_read_rows} yalnızca politikası olan
     * tabloya işler).
     */
    @Test
    void everyTableThatCarriesAProviderHasBothPolicies() throws SQLException {
        String database = "'" + ReservationClickHouse.DATABASE + "'";
        assertThat(rows(
                        ReservationClickHouse.ADMIN,
                        "SELECT name FROM system.tables WHERE database = " + database
                                + " AND engine NOT IN ('MaterializedView', 'View') AND name IN (SELECT table FROM"
                                + " system.columns WHERE database = " + database + " AND name = 'provider_id')"))
                .containsExactlyInAnyOrderElementsOf(TABLES);
        assertThat(rows(
                        ReservationClickHouse.ADMIN,
                        "SELECT table FROM system.row_policies WHERE database = " + database
                                + " AND is_restrictive AND has(apply_to_list, 'reporting_ro')"))
                .containsExactlyInAnyOrderElementsOf(TABLES);
        assertThat(rows(
                        ReservationClickHouse.ADMIN,
                        "SELECT table FROM system.row_policies WHERE database = " + database
                                + " AND NOT is_restrictive AND hasAll(apply_to_list, ['admin', 'reporting_owner',"
                                + " 'reporting_ro', 'grafana_ro'])"))
                .containsExactlyInAnyOrderElementsOf(TABLES);
    }

    /** Politikası olmayan tek tablo su seviyesi: sağlayıcı taşımaz, ayarsız okunur. */
    @Test
    void theWatermarkHasNoProviderAndNeedsNoScope() throws SQLException {
        assertThat(rows(ReservationClickHouse.READER, "SELECT count() FROM ingest_watermark"))
                .hasSize(1);
    }

    /** Kapsamdaki sağlayıcılar; testin iki sağlayıcısıyla sınırlı (başka testlerin satırları sayılmaz). */
    private List<String> providers(String user, String table, String scope) throws SQLException {
        return rows(
                user,
                "SELECT DISTINCT toString(provider_id) FROM " + table + " WHERE provider_id IN (" + uuid(orhan) + ", "
                        + uuid(zeynep) + ") ORDER BY 1 SETTINGS SQL_provider = " + scope);
    }

    private static List<String> rows(String user, String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(user);
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(sql)) {
            ArrayList<String> rows = new ArrayList<>();
            while (result.next()) {
                rows.add(result.getString(1));
            }
            return rows;
        }
    }

    private static void owner(String sql) throws SQLException {
        execute(ReservationClickHouse.OWNER, sql);
    }

    private static void admin(String sql) throws SQLException {
        execute(ReservationClickHouse.ADMIN, sql);
    }

    private static void execute(String user, String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(user);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String uuid(UUID id) {
        return "toUUID('" + id + "')";
    }

    private static String millis(Instant instant) {
        return "fromUnixTimestamp64Milli(" + instant.toEpochMilli() + ", 'UTC')";
    }
}
