// Convention plugin: veritabanı olan servis (ADR-0022, ADR-0023, ADR-0024). Servis build.gradle.kts'ine
// id("reservation.persistence") ekler ve application.yaml'ında şemasını verir (reservation.persistence.schema). Gateway
// uygulamaz: durumsuzdur.
//
//   bağlantı, Flyway ve JPA ayarları -> platform-starter (PersistenceDefaultsEnvironmentPostProcessor)
//   roller, şema, yetkiler           -> infra/postgres/init/10-service-schemas.sh (docker compose ve testler aynı betik)
//   tablolar                         -> servisin src/main/resources/db/migration/V<n>__<açıklama>.sql (Flyway)
//   entity ve Spring Data deposu     -> servisin adapter/out/persistence paketi (ArchUnit dışarıda JPA'yı yasaklar)
//   testlerdeki PostgreSQL           -> platform-starter testFixtures (ReservationPostgres), her Spring testine kendiliğinden

plugins {
    java
}

dependencies {
    // JPA (Hibernate 7) ve Spring Data JPA (ADR-0024). JDBC starter'ını da getirir: HikariCP bağlantı havuzu,
    // DataSource, JdbcTemplate ve /actuator/health'teki "db" bileşeni.
    implementation(library("spring-boot-starter-data-jpa"))
    // Migration'lar uygulama açılırken, uygulama trafiğe açılmadan önce çalışır (ADR-0023).
    implementation(library("spring-boot-starter-flyway"))
    // Sürücü ve Flyway'in PostgreSQL desteği yalnızca çalışma anında: kod bunlara bağlanmaz.
    runtimeOnly(library("postgresql"))
    runtimeOnly(library("flyway-database-postgresql"))
    // Hata kataloğu tablosunun servis belleğindeki kopyası (ADR-0027); kodu platform-starter.
    implementation(library("caffeine"))
    // Zamanlanmış işler (ADR-0044): Quartz, tetikleri servisin şemasındaki qrtz_* tablolarında tutar; kopyalar cluster
    // olur, iş bir kez çalışır. Ayarları ve tabloların göçü platform-starter'dan (SchedulingDefaultsEnvironmentPostProcessor).
    implementation(library("spring-boot-starter-quartz"))
    // JDBC span'leri (ADR-0056): DataSource sarılır, her bağlantı ve sorgu izde bir span olur. Ayarları (parametre değerleri
    // yazılmaz) platform-starter'dan (TracingDefaultsEnvironmentPostProcessor). Kod bağlanmaz, yalnızca çalışma anında.
    runtimeOnly(library("datasource-micrometer-spring-boot"))
    // Span'ler OpenTelemetry'nin veritabanı kurallarıyla (db.system.name, temizlenmiş db.query.text). spring-boot
    // modülünde optional: eklenmezse span'ler kütüphanenin kendi adlarıyla çıkar ve sorgu metni temizlenmez.
    runtimeOnly(library("datasource-micrometer-opentelemetry"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        // Ortak veritabanı testi (AbstractPostgresIsolationIT) JdbcTemplate kullanır.
        implementation(library("spring-boot-starter-jdbc"))
        // @DataJpaTest: yalnızca JPA katmanı (entity, depo, Flyway); web ve güvenlik yok (ADR-0024).
        implementation(library("spring-boot-starter-data-jpa-test"))
        // Göç testi (ör. inventory-service VenueMigrationIT, ADR-0031): Flyway kendi boş veritabanında, hedef sürüme kadar.
        implementation(library("spring-boot-starter-flyway"))
        // Şema denetimi (AbstractSchemaIT, ADR-0052): göçlerden sonra katalogda indekssiz yabancı anahtar, geçersiz ve
        // yinelenen indeks, PK'siz tablo arar.
        implementation(library("pg-index-health-core"))
    }
}
