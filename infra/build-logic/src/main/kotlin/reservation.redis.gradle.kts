// Convention plugin: Redis kullanan servis (ADR-0029). Servis build.gradle.kts'ine id("reservation.redis") ekler ve
// application.yaml'ında önekini verir (reservation.redis.namespace). Veritabanı olan servislerde ve gateway'de (istek
// sınırının sayaçları, ADR-0077).
//
//   bağlantı ayarları                -> platform-starter (RedisDefaultsEnvironmentPostProcessor)
//   kullanıcılar, yetkiler, bellek   -> infra/redis/start.sh (docker compose ve testler aynı betik)
//   anahtar ve kanal adları          -> platform-starter RedisNamespace ("inventory:..."), başka önek ACL'e takılır
//   Redis'e yazan kod                -> servisin adapter/out/redis paketi (ArchUnit dışarıda Redis'i yasaklar)
//   testlerdeki Redis                -> platform-starter testFixtures (ReservationRedis), her Spring testine kendiliğinden

plugins {
    java
}

dependencies {
    // Spring Data Redis ve Lettuce (Spring Boot'un varsayılan istemcisi). /actuator/health'e "redis" bileşenini de ekler.
    implementation(library("spring-boot-starter-data-redis"))
    // Redis komut span'leri (ADR-0061): platform-starter Lettuce'un ClientResources'ına OpenTelemetry Tracing'ini takar.
    runtimeOnly(library("opentelemetry-lettuce"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        // Redis adapter testi (ör. inventory-service RedisSlotHoldStoreIT, ADR-0032): anahtarı ve süresini Redis'ten okur,
        // ulaşılamayan bir Redis'e bağlanır, Cluster yuvasını hesaplar (Lettuce SlotHash).
        implementation(library("spring-boot-starter-data-redis"))
    }
}
