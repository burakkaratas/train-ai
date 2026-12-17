// Convention plugin: Redis kullanan servis (ADR-0029). Servis build.gradle.kts'ine id("ticketing.redis") ekler ve
// application.yaml'ında önekini verir (ticketing.redis.namespace). Bugün veritabanı olan dört serviste; gateway
// step-12'de (rate limit).
//
//   bağlantı ayarları                -> platform-starter (RedisDefaultsEnvironmentPostProcessor)
//   kullanıcılar, yetkiler, bellek   -> redis/start.sh (docker compose ve testler aynı betik)
//   anahtar ve kanal adları          -> platform-starter RedisNamespace ("event:..."), başka önek ACL'e takılır
//   Redis'e yazan kod                -> servisin adapter/out/redis paketi (ArchUnit dışarıda Redis'i yasaklar)
//   testlerdeki Redis                -> platform-starter testFixtures (TicketingRedis), her Spring testine kendiliğinden

plugins {
    java
}

dependencies {
    // Spring Data Redis ve Lettuce (Spring Boot'un varsayılan istemcisi). /actuator/health'e "redis" bileşenini de ekler.
    implementation(library("spring-boot-starter-data-redis"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        // Redis adapter testi (ör. event-service RedisSeatHoldStoreIT, ADR-0032): anahtarı ve süresini Redis'ten okur,
        // ulaşılamayan bir Redis'e bağlanır, Cluster yuvasını hesaplar (Lettuce SlotHash).
        implementation(library("spring-boot-starter-data-redis"))
    }
}
