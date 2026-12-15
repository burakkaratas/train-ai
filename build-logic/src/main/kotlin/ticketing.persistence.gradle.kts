// Convention plugin: veritabanı olan servis (ADR-0022). Servis build.gradle.kts'ine id("ticketing.persistence") ekler
// ve application.yaml'ında şemasını verir (ticketing.persistence.schema). Gateway uygulamaz: durumsuzdur.
//
//   bağlantı ayarları      -> platform-starter (PersistenceDefaultsEnvironmentPostProcessor)
//   rol, şema, yetkiler    -> postgres/init/10-service-schemas.sh (docker compose ve testler aynı betik)
//   testlerdeki PostgreSQL -> platform-starter testFixtures (TicketingPostgres), her Spring testine kendiliğinden
//
// Kalıcılık teknolojisi (JPA/Hibernate, Spring Data JDBC ya da jOOQ) step-02.3'te seçilir; şimdilik düz JDBC.

plugins {
    java
}

dependencies {
    // HikariCP bağlantı havuzu, DataSource, JdbcTemplate ve /actuator/health'teki "db" bileşeni.
    implementation(library("spring-boot-starter-jdbc"))
    // Sürücü yalnızca çalışma anında: kod PostgreSQL'e özgü sınıflara bağlanmaz.
    runtimeOnly(library("postgresql"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        // Ortak yalıtım testi (AbstractPostgresIsolationIT) JdbcTemplate kullanır.
        implementation(library("spring-boot-starter-jdbc"))
    }
}
