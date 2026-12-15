// Convention plugin: veritabanı olan servis (ADR-0022, ADR-0023). Servis build.gradle.kts'ine id("ticketing.persistence")
// ekler ve application.yaml'ında şemasını verir (ticketing.persistence.schema). Gateway uygulamaz: durumsuzdur.
//
//   bağlantı ve Flyway ayarları -> platform-starter (PersistenceDefaultsEnvironmentPostProcessor)
//   roller, şema, yetkiler      -> postgres/init/10-service-schemas.sh (docker compose ve testler aynı betik)
//   tablolar                    -> servisin src/main/resources/db/migration/V<n>__<açıklama>.sql (Flyway)
//   testlerdeki PostgreSQL      -> platform-starter testFixtures (TicketingPostgres), her Spring testine kendiliğinden
//
// Kalıcılık teknolojisi (JPA/Hibernate, Spring Data JDBC ya da jOOQ) step-02.3'te seçilir; şimdilik düz JDBC.

plugins {
    java
}

dependencies {
    // HikariCP bağlantı havuzu, DataSource, JdbcTemplate ve /actuator/health'teki "db" bileşeni.
    implementation(library("spring-boot-starter-jdbc"))
    // Migration'lar uygulama açılırken, uygulama trafiğe açılmadan önce çalışır (ADR-0023).
    implementation(library("spring-boot-starter-flyway"))
    // Sürücü ve Flyway'in PostgreSQL desteği yalnızca çalışma anında: kod bunlara bağlanmaz.
    runtimeOnly(library("postgresql"))
    runtimeOnly(library("flyway-database-postgresql"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        // Ortak veritabanı testi (AbstractPostgresIsolationIT) JdbcTemplate kullanır.
        implementation(library("spring-boot-starter-jdbc"))
    }
}
