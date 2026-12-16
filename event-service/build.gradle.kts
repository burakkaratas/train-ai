// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: build-logic/src/main/kotlin/ticketing.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("ticketing.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: ticketing.persistence.schema).
    id("ticketing.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: ticketing.redis.namespace).
    id("ticketing.redis")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
    // Bean Validation (@NotBlank, @Positive; ADR-0011) platform-starter'dan gelir: mesajları katalogdadır (ADR-0017).
}
