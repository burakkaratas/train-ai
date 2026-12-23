package com.reservation.platform.test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/**
 * Testler için gerçek bir ClickHouse (Testcontainers), yereldekiyle aynı kullanıcılarla: docker compose'un kullanıcı
 * dosyası ({@code infra/clickhouse/users.xml}) ve sunucu ayarı ({@code config.xml}, ADR-0084) burada da aynı yere konur
 * (ADR-0079). Testteki kullanıcılar, yetkiler ve sınırlar yereldekiyle birebir aynıdır.
 *
 * <p>Testcontainers'ın ClickHouse modülü değil: modül kendi kullanıcısını ortam değişkeniyle kurar, bu projede
 * {@code default} kullanıcısı yok.
 *
 * <p>Servis testlerinin bunu çağırması gerekmez: {@code reservation.clickhouse.database} ayarlı her Spring Boot testine
 * {@link ReservationClickHouseContextCustomizerFactory} kendiliğinden bağlar. Container JVM başına bir kez ve ilk
 * kullanımda başlar (holder idiom); testler bitince Ryuk siler.
 */
public final class ReservationClickHouse {

    /** infra/compose.yaml'daki imajla aynı tutulmalı: test ile yerel ortam aynı ClickHouse sürümünü kullanır. */
    public static final String IMAGE = "clickhouse/clickhouse-server:26.8.73.10-alpine";

    /** Okuma modelinin veritabanı. */
    public static final String DATABASE = "reporting";

    /** Bakım kullanıcısı: testlerde yalnızca sunucunun ayarlarını denetlemek için. Servisler kullanmaz. */
    public static final String ADMIN = "admin";

    public static final String OWNER = "reporting_owner";
    public static final String INGEST = "reporting_ingest";
    public static final String READER = "reporting_ro";
    public static final String GRAFANA = "grafana_ro";

    static final int HTTP_PORT = 8123;
    static final String USERS = "/etc/clickhouse-server/users.d/reservation.xml";
    static final String CONFIG = "/etc/clickhouse-server/config.d/reservation.xml";

    private ReservationClickHouse() {}

    private static final class Holder {
        private static final GenericContainer<?> CONTAINER = start();

        private static GenericContainer<?> start() {
            // try-with-resources değil: container test JVM'i boyunca açık kalmalı, Ryuk kapatır.
            @SuppressWarnings("resource")
            GenericContainer<?> container = new GenericContainer<>(IMAGE)
                    .withExposedPorts(HTTP_PORT)
                    .withEnv("CLICKHOUSE_SKIP_USER_SETUP", "1")
                    .withEnv("CLICKHOUSE_ADMIN_PASSWORD", password(ADMIN))
                    .withEnv("REPORTING_OWNER_CLICKHOUSE_PASSWORD", password(OWNER))
                    .withEnv("REPORTING_INGEST_CLICKHOUSE_PASSWORD", password(INGEST))
                    .withEnv("REPORTING_RO_CLICKHOUSE_PASSWORD", password(READER))
                    .withEnv("GRAFANA_RO_CLICKHOUSE_PASSWORD", password(GRAFANA))
                    .withCopyFileToContainer(MountableFile.forClasspathResource("clickhouse/users.xml", 0644), USERS)
                    .withCopyFileToContainer(MountableFile.forClasspathResource("clickhouse/config.xml", 0644), CONFIG)
                    .waitingFor(Wait.forHttp("/ping").forPort(HTTP_PORT).forStatusCode(200));
            container.start();
            return container;
        }
    }

    /** JDBC v2 adresi (HTTP), veritabanıyla: {@code jdbc:clickhouse:http://host:port/reporting}. */
    public static String url() {
        return serverUrl() + "/" + DATABASE;
    }

    /**
     * Veritabanısız adres: okuma modelinin veritabanını oluşturan bağlantı (sahibi). Veritabanı yokken
     * {@link #url()} ile bağlanılamaz (UNKNOWN_DATABASE).
     */
    public static String serverUrl() {
        return "jdbc:clickhouse:http://" + Holder.CONTAINER.getHost() + ":" + Holder.CONTAINER.getMappedPort(HTTP_PORT);
    }

    /**
     * Sunucuyu dondurur (ADR-0082): bağlantılar açık kalır ama yanıt gelmez, istemci zaman aşımına düşer. Okuma modelinin
     * tüketicisi yazamazken olayları kaybetmemeli, DLT'ye de boşaltmamalı.
     */
    public static void pause() {
        DockerClientFactory.instance()
                .client()
                .pauseContainerCmd(Holder.CONTAINER.getContainerId())
                .exec();
    }

    /** Dondurulan sunucuyu sürdürür. */
    public static void unpause() {
        DockerClientFactory.instance()
                .client()
                .unpauseContainerCmd(Holder.CONTAINER.getContainerId())
                .exec();
    }

    /** Kullanıcının parolası: compose'un yerel varsayılanı, kullanıcının adı. */
    public static String password(String user) {
        return user;
    }

    /** Kullanıcının kendi parolasıyla doğrudan bağlantı (Spring'siz testler için). */
    public static Connection connect(String user) throws SQLException {
        return connect(user, password(user));
    }

    public static Connection connect(String user, String password) throws SQLException {
        return DriverManager.getConnection(url(), credentials(user, password));
    }

    /** Veritabanısız bağlantı ({@link #serverUrl()}). */
    public static Connection connectToServer(String user) throws SQLException {
        return DriverManager.getConnection(serverUrl(), credentials(user, password(user)));
    }

    private static Properties credentials(String user, String password) {
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        return properties;
    }
}
