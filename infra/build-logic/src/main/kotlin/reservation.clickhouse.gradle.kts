// Convention plugin: okuma modeli ClickHouse'ta olan servis (ADR-0079, ADR-0080, ADR-0081). Servis build.gradle.kts'ine
// id("reservation.clickhouse") ekler ve application.yaml'ında adresini verir (reservation.clickhouse.url, database). Bugün
// yalnızca reporting-service.
//
//   kullanıcılar, yetkiler, kotalar  -> infra/clickhouse/users.xml (docker compose ve testler aynı dosya)
//   satır politikası                 -> reporting göçü (V11) + infra/clickhouse/config.xml (ADR-0084)
//   tablolar                         -> servisin src/main/resources/db/clickhouse/migration/V<n>__<açıklama>.sql
//                                       (platform-starter ClickHouseMigrator, açılışta şemanın sahibiyle)
//   servisin DataSource'u            -> platform-starter: salt okur kullanıcı (reporting_ro), HikariCP
//   sorgular                         -> servisin adapter/out/clickhouse paketi (ArchUnit dışarıda JDBC'yi yasaklar)
//   testlerdeki ClickHouse           -> platform-starter testFixtures (ReservationClickHouse), her Spring testine kendiliğinden

plugins {
    java
}

dependencies {
    // JdbcClient ve HikariCP. Spring Boot'un kendi DataSource'u geri çekilir, platformunki kurulur; /actuator/health'teki
    // "db" bileşeni de bu DataSource'u sorar.
    implementation(library("spring-boot-starter-jdbc"))
    // JDBC v2 sürücüsü yalnızca çalışma anında: kod java.sql'e bağlanır, sürücüye değil.
    runtimeOnly(library("clickhouse-jdbc"))
    // JDBC span'leri (ADR-0061) ve havuz metrikleri (ADR-0062): platform her DataSource'u sarar, ClickHouse'ta da.
    runtimeOnly(library("opentelemetry-jdbc"))
    runtimeOnly(library("opentelemetry-hikaricp"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        // Ortak ClickHouse testi (AbstractClickHouseIsolationIT) kullanıcıları doğrudan JDBC ile sınar; rapor testleri
        // örnek satırları sahibin kullanıcısıyla yazar.
        implementation(library("spring-boot-starter-jdbc"))
        implementation(library("clickhouse-jdbc"))
    }
}
