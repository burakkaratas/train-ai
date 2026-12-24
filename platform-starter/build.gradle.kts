// Ortak auto-configuration kütüphanesi (ADR-0013). Uygulama değil: Spring Boot eklentisi yok, çalıştırılabilir jar üretmez.
// Servis bu jar'ı classpath'e alınca içindeki @AutoConfiguration sınıfları kendiliğinden devreye girer.
plugins {
    id("reservation.java-conventions")
    `java-library`
    // Servislerin testlerinde kullanılan ortak yardımcılar: src/testFixtures/java (Keycloak container'ı, güvenlik testi).
    `java-test-fixtures`
}

dependencies {
    // api: servisler Spring Security'yi ayrıca eklemez, bu kütüphaneyle birlikte gelir.
    api(libs.spring.boot.starter.security.oauth2.resource.server)
    api(libs.spring.boot.starter.security.oauth2.client)
    api(libs.spring.boot.starter.restclient)
    // ADR-0069: HTTP Interface gruplarının devre kesicisi; servisler Resilience4j tipini görmez.
    implementation(libs.resilience4j.circuitbreaker)
    // ADR-0015: OpenAPI belgesi (/v3/api-docs) ve Swagger UI. api: servis ayrıca eklemez, belge ayarları da buradan gelir.
    api(libs.springdoc.openapi.starter.webmvc.ui)
    // ADR-0016, ADR-0061: izler. Hata yanıtındaki ve loglardaki traceId aynı; izler OTLP ile Collector'a gider (ayarlar
    // TracingDefaultsEnvironmentPostProcessor'da). OpenTelemetry SDK'sı Boot'un modülüyle, enstrümantasyon platformda,
    // Micrometer yok. api: servisler ayrıca eklemez.
    api(libs.spring.boot.opentelemetry)
    api(libs.opentelemetry.exporter.otlp)
    implementation(libs.opentelemetry.spring.webmvc)
    implementation(libs.opentelemetry.spring.web)
    // ADR-0062: JVM metrikleri her serviste.
    implementation(libs.opentelemetry.runtime.telemetry)
    // ADR-0063: sürekli profil (Pyroscope Java SDK'sı, programatik başlatma) ve span profilleri; adres yoksa kapalı.
    implementation(libs.pyroscope.agent)
    implementation(libs.pyroscope.otel)
    compileOnly(libs.errorprone.annotations)
    // ADR-0017: Bean Validation beş projede de var ve alan mesajları aynı hata kataloğundan, isteğin dilinde gelir.
    api(libs.spring.boot.starter.validation)
    // Sadece derleme için: kütüphane servlet uygulamalarında çalışır, Tomcat'i servis getirir.
    compileOnly(libs.jakarta.servlet.api)
    compileOnly(libs.spring.webmvc)
    // ADR-0026: hata kataloğunun veritabanı katmanı ve platformun migration'ları. Yalnızca derleme için: JDBC'yi ve
    // Flyway'i veritabanı olan servis getirir (build-logic reservation.persistence); gateway'e girmez.
    compileOnly(libs.spring.boot.starter.jdbc)
    compileOnly(libs.spring.boot.starter.flyway)
    // ADR-0027: kataloğun önbelleği. Caffeine'i veritabanı olan servis getirir (reservation.persistence); platform derler.
    compileOnly(libs.caffeine)
    // ADR-0029: Redis bağlantısının varsayılanları ve anahtar adları. Spring Data Redis'i Redis kullanan servis getirir
    // (build-logic reservation.redis; gateway de, ADR-0077: hız sınırı).
    compileOnly(libs.spring.boot.starter.data.redis)
    // ADR-0044: Quartz'ın varsayılanları, iş tanımı yardımcıları ve platformun kendi işi (idempotent_request temizliği).
    // Quartz'ı veritabanı olan servis getirir (build-logic reservation.persistence); gateway'e girmez.
    compileOnly(libs.spring.boot.starter.quartz)
    // ADR-0072: Kafka'nın varsayılanları, hata işleyici ve DLT, topic tanımları. Spring Kafka'yı olay yayınlayan ya da
    // dinleyen servis getirir (build-logic reservation.kafka).
    compileOnly(libs.spring.boot.starter.kafka)
    // Avro'nun sınıf güvenlik denetimi: üretilen olay sınıflarının paketi güvenilir (ADR-0072).
    compileOnly(libs.avro)
    // ADR-0061: JDBC, Lettuce ve Quartz enstrümantasyonu yalnızca o kütüphane olan serviste (build-logic runtimeOnly verir).
    compileOnly(libs.opentelemetry.jdbc)
    compileOnly(libs.opentelemetry.lettuce)
    compileOnly(libs.opentelemetry.quartz)
    compileOnly(libs.opentelemetry.hikaricp)
    compileOnly(libs.opentelemetry.kafka.clients)
    compileOnly(libs.opentelemetry.spring.kafka)
    compileOnly(libs.hikaricp)
    testImplementation(libs.opentelemetry.jdbc)
    testImplementation(libs.opentelemetry.lettuce)
    testImplementation(libs.opentelemetry.quartz)
    testImplementation(libs.opentelemetry.hikaricp)
    testImplementation(libs.spring.boot.starter.kafka)
    testImplementation(libs.avro)
    testImplementation(libs.hikaricp)

    testImplementation(libs.spring.boot.starter.webmvc)
    // Katalog birim testleri DataAccessException'ı tanımalı. Starter değil: Boot'un DataSource auto-configuration'ı
    // platform-starter'ın veritabanısız testlerine girmesin.
    testImplementation(libs.spring.jdbc)
    testImplementation(libs.caffeine)
    testImplementation(libs.spring.boot.starter.data.redis)
    // ADR-0044: iş tanımı yardımcılarının birim testi.
    testImplementation(libs.spring.boot.starter.quartz)
    // ADR-0052: partition bakımının auto-configuration testi (Flyway sahte, sınıfları gerçek).
    testImplementation(libs.spring.boot.starter.flyway)
    testImplementation(libs.spring.boot.starter.actuator)
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.spring.boot.starter.security.oauth2.resource.server.test)
    // ADR-0016: ErrorCatalogTest (testFixtures) ve ortak mimari kurallarının bir kısmı bu kütüphanede de çalışır.
    testImplementation(testFixtures(project()))
    testImplementation(libs.architecture.rules)

    // testFixtures: servisler integrationTestImplementation(testFixtures(libs.platform.starter)) ile kullanır.
    testFixturesImplementation(platform(libs.spring.boot.bom))
    testFixturesApi(libs.testcontainers.keycloak)
    testFixturesApi(libs.testcontainers.junit.jupiter)
    // ADR-0022: servislerin testlerindeki PostgreSQL (ReservationPostgres). JDBC yalnızca derleme için: veritabanı olmayan
    // gateway'in testlerine JdbcTemplate ve DataSource auto-configuration'ı girmesin; servis kendi JDBC'sini getirir.
    testFixturesApi(libs.testcontainers.postgresql)
    testFixturesCompileOnly(libs.spring.jdbc)
    // ADR-0052: şema denetimi (AbstractSchemaIT). Yalnızca derleme için; veritabanlı servis build-logic'ten alır.
    testFixturesCompileOnly(libs.pg.index.health.core)
    // ADR-0025: SQL sayacı ve sorgu planı (SqlStatements, QueryPlan) Hibernate'e dayanır. Yine yalnızca derleme için:
    // JPA'yı servis kendi getirir (build-logic reservation.persistence), gateway'in testlerine girmez.
    testFixturesCompileOnly(libs.spring.boot.starter.data.jpa.test)
    // ADR-0027: önbelleğin isabet/kaçırma sayaçları (AbstractErrorMessageOverrideIT, Caffeine stats). Yalnızca derleme için:
    // önbelleği veritabanı olan servis getirir (build-logic reservation.persistence).
    testFixturesCompileOnly(libs.caffeine)
    // ADR-0029: servislerin testlerindeki Redis (ReservationRedis, AbstractRedisIsolationIT). Yalnızca derleme için: Spring Data
    // Redis'i servis kendi getirir (build-logic reservation.redis).
    testFixturesCompileOnly(libs.spring.boot.starter.data.redis)
    // Redis sağlık denetimi (DataRedisHealthIndicator) Actuator'ın sağlık API'sine dayanır; servislerde Actuator var.
    testFixturesCompileOnly(libs.spring.boot.starter.actuator)
    // ADR-0044: ortak Quartz testleri (AbstractQuartzClusterIT, temizlik işi). Quartz'ı, JDBC'yi ve Flyway'i veritabanı olan
    // servis getirir (build-logic reservation.persistence); gateway'in testlerine girmez.
    testFixturesCompileOnly(libs.spring.boot.starter.quartz)
    // Kafka ve kayıt servisi (ADR-0072): KafkaContainer'ı olay kullanan servis getirir (build-logic reservation.kafka).
    testFixturesCompileOnly(libs.testcontainers.kafka)
    // ADR-0075: AbstractOutboxIT olayı servisin Avro sınıfıyla yazar, Kafka'dan servisin tüketici ayarlarıyla okur.
    testFixturesCompileOnly(libs.spring.boot.starter.kafka)
    testFixturesCompileOnly(libs.avro)
    testFixturesCompileOnly(libs.spring.boot.starter.jdbc)
    testFixturesCompileOnly(libs.spring.boot.starter.flyway)
    // AbstractServiceCallIT devreleri sıfırlar; tip derlemede gerekir, çalışma zamanında platformun kendi bağımlılığı.
    testFixturesCompileOnly(libs.resilience4j.circuitbreaker)
    testFixturesApi(libs.spring.boot.starter.webmvc.test)
    testFixturesApi(libs.spring.boot.resttestclient)
    // ADR-0061: iz testi (AbstractTracingIT) span'leri bellekte toplar.
    testFixturesApi(libs.opentelemetry.sdk.testing)
    // ADR-0060: her servisin StructuredLoggingIT'i satırları JSON Schema'ya karşı doğrular (LogLineSchema). Jackson 3 tabanlı.
    testFixturesImplementation(libs.json.schema.validator)
    testFixturesImplementation(libs.jspecify)
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        implementation(testFixtures(project()))
        implementation(libs.spring.boot.starter.webmvc)
        // Ortak güvenlik testi sağlık uç noktasını da denetler; servislerde Actuator build-logic'ten gelir.
        implementation(libs.spring.boot.starter.actuator)
        // ADR-0028: eşzamanlı değişiklik hatası (spring-tx, ConcurrencyFailureException). Starter değil: DataSource yok.
        implementation(libs.spring.jdbc)
        // MonthlyPartitionsIT: şemanın sahibiyle doğrudan bağlantı, Spring'siz (ADR-0052).
        implementation(libs.postgresql)
        implementation(libs.opentelemetry.jdbc)
        implementation(libs.opentelemetry.lettuce)
        implementation(libs.opentelemetry.quartz)
        implementation(libs.opentelemetry.hikaricp)
        // ADR-0069: ServiceClientResilienceIT'nin hata enjeksiyonu (503, kopan bağlantı, gecikme).
        implementation(libs.wiremock.jetty12)
        // ADR-0069: testler devrenin durumunu okur (CircuitBreaker.State); ana kodda implementation, dışa açılmaz.
        implementation(libs.resilience4j.circuitbreaker)
        // ADR-0075: OutboxRelayIT: yayınlayıcı gerçek PostgreSQL'de, Kafka'nın yerine MockProducer (kafka-clients),
        // temizlik işi Quartz Job'u. Starter değil: Boot'un Kafka ve Quartz auto-configuration'ı öbür IT'lere girmesin.
        implementation(libs.spring.kafka)
        // ADR-0087: KafkaConsumerLagIT gerçek Kafka'yla (ReservationKafka: testFixtures yalnızca derlemede görür).
        implementation(libs.testcontainers.kafka)
        implementation(libs.avro)
        implementation(libs.quartz)
        // ADR-0077: RateLimiterIT: sayaç gerçek Redis'te, gateway'in ACL kullanıcısıyla. Starter değil: Boot'un Redis
        // auto-configuration'ı öbür IT'lere girmesin.
        implementation(libs.spring.data.redis)
        implementation(libs.lettuce.core)
        // ADR-0079: ClickHouseIsolationIT okuma modelinin kullanıcılarını doğrudan JDBC ile sınar. ADR-0081:
        // ClickHouseMigratorIT okuyucunun DataSource'unu (HikariCP) açar.
        implementation(libs.clickhouse.jdbc)
        implementation(libs.hikaricp)
    }
}

// ADR-0048: sözleşme testlerinin ortak yardımcıları (src/contractTestFixtures/java). testFixtures'tan ayrı: orada her Spring
// testine PostgreSQL ve Redis bağlayan ContextCustomizerFactory'ler ve Testcontainers var; sözleşme testinin sınıf yoluna
// girmezler, contractTest Docker'sız kalır. Servisler build-logic'in reservation.contract-test eklentisiyle alır.
val contractTestFixtures: SourceSet = sourceSets.create("contractTestFixtures")

java {
    registerFeature("contractTestFixtures") {
        usingSourceSet(contractTestFixtures)
    }
}

dependencies {
    "contractTestFixturesApi"(project())
    "contractTestFixturesImplementation"(platform(libs.spring.boot.bom))
    "contractTestFixturesImplementation"(platform(libs.stubborn.contract.bom))
    // WireMock'un getirdiği Guava'nın tabanı (catalog'daki "guava-contract-test" notu).
    constraints {
        "contractTestFixturesImplementation"(libs.guava.contract.test) { because("WireMock 3.13.2 açıklı Guava 33.5.0'ı getirir") }
    }
    // Üreticide MockMvc'nin RestAssured'a bağlanması, tüketicide stub runner ve HTTP istemcisi dilimi.
    "contractTestFixturesApi"(libs.stubborn.contract.starter.verifier)
    "contractTestFixturesApi"(libs.stubborn.contract.starter.stub.runner)
    "contractTestFixturesApi"(libs.spring.boot.starter.webmvc.test)
    "contractTestFixturesApi"(libs.spring.boot.starter.security.oauth2.resource.server.test)
    "contractTestFixturesImplementation"(libs.jspecify)
    // Mesaj sözleşmelerinin yardımcıları (ADR-0072, ADR-0074): Kafka şablonu ve Avro kaydı. Yalnızca derlemede: olay
    // yayınlayan ya da dinleyen servis ikisini reservation.kafka ile zaten getirir, öbürleri bu sınıflara dokunmaz.
    "contractTestFixturesCompileOnly"(libs.spring.boot.starter.kafka)
    "contractTestFixturesCompileOnly"(libs.avro)
}

// Tek kaynak: Keycloak container'ı, docker compose'un kullandığı realm dosyasının aynısını içe aktarır.
// Dosya kopyalanmaz, build sırasında testFixtures jar'ına classpath kaynağı olarak eklenir.
tasks.named<ProcessResources>("processTestFixturesResources") {
    from(layout.projectDirectory.dir("../infra/keycloak")) {
        include("reservation-realm.json")
        into("keycloak")
    }
}

// Tek kaynak: PostgreSQL container'ı, docker compose'un çalıştırdığı hazırlık betiğinin aynısını çalıştırır (ADR-0022).
tasks.named<ProcessResources>("processTestFixturesResources") {
    from(layout.projectDirectory.dir("../infra/postgres")) {
        include("init/*.sh")
        into("postgres")
    }
}

// Tek kaynak: ClickHouse container'ı, docker compose'un kullanıcı dosyasının aynısıyla açılır (ADR-0079).
tasks.named<ProcessResources>("processTestFixturesResources") {
    from(layout.projectDirectory.dir("../infra/clickhouse")) {
        include("users.xml", "config.xml")
        into("clickhouse")
    }
}

// Tek kaynak: Redis container'ı, docker compose'un başlatma betiğinin aynısıyla açılır (ADR-0029).
tasks.named<ProcessResources>("processTestFixturesResources") {
    from(layout.projectDirectory.dir("../infra/redis")) {
        include("start.sh")
        into("redis")
    }
}

// ADR-0028: kütüphanenin domain'i yok; mutasyon testi buradaki saf mantığa bakar: sürüm karşılaştırması (If-Match) ve
// hata kataloğu (mesaj seçimi, önbellek), Idempotency-Key biçimi (ADR-0047), ClickHouse göç dosyasının kuralları
// (ADR-0080). JdbcErrorMessageStore veritabanı, Redis* sınıfları Redis, ClickHouseMigrator ClickHouse ister (ADR-0030);
// IT'lerde sınanırlar, PIT IT koşmaz.
pitest {
    targetClasses = setOf(
        "com.reservation.platform.concurrency.*",
        "com.reservation.platform.error.catalog.*",
        "com.reservation.platform.idempotency.IdempotencyKey",
        "com.reservation.platform.clickhouse.ClickHouseMigration",
        "com.reservation.platform.clickhouse.ClickHouseMigrations",
        "com.reservation.platform.clickhouse.ClickHouseReads",
    )
    excludedClasses = setOf(
        "com.reservation.platform.concurrency.web.*",
        "com.reservation.platform.error.catalog.JdbcErrorMessageStore",
        "com.reservation.platform.error.catalog.Redis*",
    )
    // error.admin: mesaj değiştirme kuralları katalogun parametre sayımını ve önbelleğin listesini kullanır.
    targetTests = setOf(
        "com.reservation.platform.concurrency.*",
        "com.reservation.platform.error.catalog.*",
        "com.reservation.platform.error.admin.*",
        "com.reservation.platform.idempotency.*",
        "com.reservation.platform.clickhouse.*",
    )
}
